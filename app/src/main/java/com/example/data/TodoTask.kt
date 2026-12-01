package com.example.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class TaskCategory(val label: String, val shortLabel: String) {
    HOME("Home", "Home"),
    WORK("Work", "Work"),
    SHOPPING("Shopping", "Shopping"),
    HEALTH("Health", "Health"),
    PRAYER_ROUTINE("Daily Routine", "Routine"),
    OTHER("Other", "Other");

    companion object {
        fun fromRaw(raw: String?): TaskCategory =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: OTHER
    }
}

enum class TaskPriority(val label: String, val rank: Int) {
    URGENT("Urgent", 3),
    HIGH("High", 2),
    MEDIUM("Medium", 1),
    LOW("Low", 0);

    companion object {
        fun fromRaw(raw: String?): TaskPriority =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: MEDIUM
    }
}

enum class TaskRecurrence(val label: String) {
    NONE("One-time"),
    DAILY("Daily"),
    WEEKLY("Weekly");

    companion object {
        fun fromRaw(raw: String?): TaskRecurrence =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: NONE
    }
}

enum class TaskAlertMode(
    val modalLabel: String,
    val settingsLabel: String,
    val badgeLabel: String,
    val description: String
) {
    ALARM(
        modalLabel = "Alarm Mode",
        settingsLabel = "Alarm (Sound)",
        badgeLabel = "Alarm",
        description = "Loud ringing sound at scheduled time"
    ),
    SILENT(
        modalLabel = "Silent / Vibrate Mode",
        settingsLabel = "Silent Alarm (Vibration)",
        badgeLabel = "Vibrate",
        description = "Vibration only, no ringtone"
    ),
    NOTIFICATION(
        modalLabel = "Notification Mode",
        settingsLabel = "Notification Only",
        badgeLabel = "Notification",
        description = "Standard notification banner only"
    );

    companion object {
        fun fromRaw(raw: String?): TaskAlertMode =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: SILENT
    }
}

@Keep
@IgnoreExtraProperties
data class TodoTask(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val originalTranscript: String = "",
    val spokenConfirmation: String = "",
    val category: String = TaskCategory.OTHER.name,
    val priority: String = TaskPriority.MEDIUM.name,
    val recurrence: String = TaskRecurrence.NONE.name,
    val alertMode: String = TaskAlertMode.SILENT.name,
    val completed: Boolean = false,
    val dueAtMillis: Long? = null,
    val snoozeCount: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val taskCategory: TaskCategory
        get() = TaskCategory.fromRaw(category)

    val taskPriority: TaskPriority
        get() = TaskPriority.fromRaw(priority)

    val taskRecurrence: TaskRecurrence
        get() = TaskRecurrence.fromRaw(recurrence)

    val taskAlertMode: TaskAlertMode
        get() = TaskAlertMode.fromRaw(alertMode)
}
