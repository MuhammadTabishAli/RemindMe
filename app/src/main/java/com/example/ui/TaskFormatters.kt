package com.example.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LocalHospital
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.ShoppingBag
import androidx.compose.material.icons.rounded.Vibration
import androidx.compose.material.icons.rounded.WorkOutline
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.example.data.TaskAlertMode
import com.example.data.TaskCategory
import com.example.data.TaskPriority
import com.example.ui.theme.PriorityHigh
import com.example.ui.theme.PriorityLow
import com.example.ui.theme.PriorityMedium
import com.example.ui.theme.PriorityUrgent
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

fun TaskCategory.icon(): ImageVector = when (this) {
    TaskCategory.HOME -> Icons.Rounded.Home
    TaskCategory.WORK -> Icons.Rounded.WorkOutline
    TaskCategory.SHOPPING -> Icons.Rounded.ShoppingBag
    TaskCategory.HEALTH -> Icons.Rounded.LocalHospital
    TaskCategory.PRAYER_ROUTINE -> Icons.Rounded.Schedule
    TaskCategory.OTHER -> Icons.Rounded.MoreHoriz
}

fun TaskAlertMode.icon(): ImageVector = when (this) {
    TaskAlertMode.ALARM -> Icons.Rounded.Alarm
    TaskAlertMode.SILENT -> Icons.Rounded.Vibration
    TaskAlertMode.NOTIFICATION -> Icons.Rounded.NotificationsNone
}

fun TaskPriority.color(): Color = when (this) {
    TaskPriority.URGENT -> PriorityUrgent
    TaskPriority.HIGH -> PriorityHigh
    TaskPriority.MEDIUM -> PriorityMedium
    TaskPriority.LOW -> PriorityLow
}

fun formatDueTimeEnglish(dueAtMillis: Long?): Pair<String, Boolean> {
    if (dueAtMillis == null || dueAtMillis <= 0L) return "No time set" to false

    val now = System.currentTimeMillis()
    val isOverdue = dueAtMillis < now

    val targetCal = Calendar.getInstance().apply { timeInMillis = dueAtMillis }
    val todayCal = Calendar.getInstance()
    val tomorrowCal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, 1) }

    val timeStr = SimpleDateFormat("h:mm a", Locale.US).format(Date(dueAtMillis))

    val dayPrefix = when {
        isSameDay(targetCal, todayCal) -> "Today"
        isSameDay(targetCal, tomorrowCal) -> "Tomorrow"
        else -> SimpleDateFormat("EEE, d MMM", Locale.US).format(Date(dueAtMillis))
    }

    val label = if (isOverdue) "$dayPrefix, $timeStr (Overdue)" else "$dayPrefix, $timeStr"
    return label to isOverdue
}

fun isDueToday(dueAtMillis: Long?): Boolean {
    if (dueAtMillis == null || dueAtMillis <= 0L) return false
    val targetCal = Calendar.getInstance().apply { timeInMillis = dueAtMillis }
    val todayCal = Calendar.getInstance()
    return isSameDay(targetCal, todayCal)
}

fun formatHourMinute(hour: Int, minute: Int): String {
    val cal = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, hour)
        set(Calendar.MINUTE, minute)
    }
    return SimpleDateFormat("h:mm a", Locale.US).format(cal.time)
}

private fun isSameDay(a: Calendar, b: Calendar): Boolean {
    return a.get(Calendar.YEAR) == b.get(Calendar.YEAR) &&
        a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
}
