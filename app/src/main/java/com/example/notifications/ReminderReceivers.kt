package com.example.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.data.PreferencesRepository
import com.example.data.TaskAlertMode
import com.example.data.TaskPriority
import com.example.data.TaskRecurrence
import com.example.data.TaskRepository
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val taskId = intent.getStringExtra(EXTRA_TASK_ID) ?: return
        val title = intent.getStringExtra(EXTRA_TITLE) ?: "Task Reminder"
        val categoryLabel = intent.getStringExtra(EXTRA_CATEGORY) ?: "Reminder"
        val priority = TaskPriority.fromRaw(intent.getStringExtra(EXTRA_PRIORITY))
        val recurrence = TaskRecurrence.fromRaw(intent.getStringExtra(EXTRA_RECURRENCE))
        val alertMode = TaskAlertMode.fromRaw(intent.getStringExtra(EXTRA_ALERT_MODE))

        NotificationHelper.showTaskReminder(
            context = context,
            taskId = taskId,
            title = title,
            categoryLabel = categoryLabel,
            priority = priority,
            recurrence = recurrence,
            alertMode = alertMode
        )
    }

    companion object {
        const val EXTRA_TASK_ID = "extra_task_id"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_CATEGORY = "extra_category"
        const val EXTRA_PRIORITY = "extra_priority"
        const val EXTRA_RECURRENCE = "extra_recurrence"
        const val EXTRA_ALERT_MODE = "extra_alert_mode"
    }
}

class ReminderActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val taskId = intent.getStringExtra(EXTRA_TASK_ID) ?: return
        val notifId = intent.getIntExtra(EXTRA_NOTIF_ID, taskId.hashCode())
        val action = intent.action ?: return

        NotificationHelper.cancelNotification(context, notifId)

        val uid = Firebase.auth.currentUser?.uid
        if (uid.isNullOrBlank()) return

        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val repo = TaskRepository(context)
                val task = repo.getTask(uid, taskId) ?: return@launch
                when (action) {
                    ACTION_COMPLETE -> {
                        val updated = repo.markCompletedOrAdvance(task).getOrNull()
                        if (updated != null) {
                            if (updated.completed) {
                                ReminderScheduler.cancelTaskReminder(context, updated.id)
                            } else {
                                ReminderScheduler.scheduleTaskReminder(context, updated)
                            }
                        }
                    }
                    ACTION_SNOOZE_10M -> {
                        repo.snoozeTask(task, 10L).getOrNull()?.let {
                            ReminderScheduler.scheduleTaskReminder(context, it)
                        }
                    }
                    ACTION_SNOOZE_1H -> {
                        repo.snoozeTask(task, 60L).getOrNull()?.let {
                            ReminderScheduler.scheduleTaskReminder(context, it)
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error handling notification action=$action", e)
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private const val TAG = "ReminderActionReceiver"
        const val ACTION_COMPLETE = "com.remindme2.app.ACTION_COMPLETE"
        const val ACTION_SNOOZE_10M = "com.remindme2.app.ACTION_SNOOZE_10M"
        const val ACTION_SNOOZE_1H = "com.remindme2.app.ACTION_SNOOZE_1H"
        const val EXTRA_TASK_ID = "extra_task_id"
        const val EXTRA_NOTIF_ID = "extra_notif_id"
    }
}

class MorningSummaryReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val prefs = PreferencesRepository(context).settingsFlow.first()
                ReminderScheduler.scheduleMorningSummary(
                    context = context,
                    enabled = prefs.morningSummaryEnabled,
                    hour = prefs.morningSummaryHour,
                    minute = prefs.morningSummaryMinute
                )

                val uid = Firebase.auth.currentUser?.uid
                if (!uid.isNullOrBlank()) {
                    val pendingTasks = TaskRepository(context)
                        .getPendingTasksOnce(uid)
                        .getOrDefault(emptyList())
                        .sortedByDescending { it.taskPriority.rank }
                    NotificationHelper.showMorningSummary(context, pendingTasks)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Morning summary execution failed", e)
            } finally {
                pendingResult.finish()
            }
        }
    }

    private companion object {
        const val TAG = "MorningSummaryReceiver"
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val prefs = PreferencesRepository(context).settingsFlow.first()
                ReminderScheduler.scheduleMorningSummary(
                    context = context,
                    enabled = prefs.morningSummaryEnabled,
                    hour = prefs.morningSummaryHour,
                    minute = prefs.morningSummaryMinute
                )
                val uid = Firebase.auth.currentUser?.uid
                if (!uid.isNullOrBlank()) {
                    val pendingTasks = TaskRepository(context)
                        .getPendingTasksOnce(uid)
                        .getOrDefault(emptyList())
                    ReminderScheduler.syncTaskReminders(context, pendingTasks)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Boot rescheduling failed", e)
            } finally {
                pendingResult.finish()
            }
        }
    }

    private companion object {
        const val TAG = "BootReceiver"
    }
}
