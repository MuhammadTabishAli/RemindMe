package com.example.ai

import com.example.data.TaskCategory
import com.example.data.TaskPriority
import com.example.data.TaskRecurrence

enum class VoiceIntent {
    ADD_TASK,
    COMPLETE_TASK;

    companion object {
        fun fromRaw(raw: String?): VoiceIntent =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: ADD_TASK
    }
}

data class ParsedVoiceAction(
    val intent: VoiceIntent,
    val matchedTaskId: String?,
    val title: String,
    val originalTranscript: String,
    val spokenConfirmation: String,
    val category: TaskCategory,
    val priority: TaskPriority,
    val recurrence: TaskRecurrence,
    val dueAtMillis: Long?
)
