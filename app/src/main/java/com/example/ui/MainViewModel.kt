package com.example.ui

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.ApiKeyRequiredException
import com.example.ai.ParsedVoiceAction
import com.example.ai.VoiceIntent
import com.example.ai.VoiceTaskParser
import com.example.data.ApiKeySource
import com.example.data.AppSettings
import com.example.data.GeminiKeyStore
import com.example.data.PreferencesRepository
import com.example.data.TaskAlertMode
import com.example.data.TaskCategory
import com.example.data.TaskPriority
import com.example.data.TaskRecurrence
import com.example.data.TaskRepository
import com.example.data.TodoTask
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

sealed interface VoiceCaptureState {
    data object Idle : VoiceCaptureState
    data object Recording : VoiceCaptureState
    data object Processing : VoiceCaptureState
    data class Confirmed(
        val transcript: String,
        val confirmationText: String,
        val taskTitle: String,
        val category: TaskCategory,
        val priority: TaskPriority,
        val recurrence: TaskRecurrence,
        val alertMode: TaskAlertMode,
        val dueAtMillis: Long?,
        val wasCompletionIntent: Boolean = false
    ) : VoiceCaptureState
    data class Error(
        val message: String,
        val isApiKeyIssue: Boolean = false
    ) : VoiceCaptureState
}

enum class TaskFilter(val label: String) {
    ALL("All"),
    TODAY("Today"),
    URGENT("Urgent"),
    RECURRING("Recurring"),
    DONE("Done")
}

class MainViewModel(
    private val repository: TaskRepository,
    private val preferencesRepository: PreferencesRepository,
    private val keyStore: GeminiKeyStore,
    private val voiceParser: VoiceTaskParser,
    private val currentUserId: String
) : ViewModel() {

    val tasksState: StateFlow<UiState<List<TodoTask>>> = repository.observeTasks(currentUserId)
        .map<List<TodoTask>, UiState<List<TodoTask>>> { list ->
            val sorted = list.sortedWith(
                compareBy<TodoTask> { it.completed }
                    .thenBy { it.dueAtMillis ?: Long.MAX_VALUE }
                    .thenByDescending { it.taskPriority.rank }
                    .thenByDescending { it.createdAt ?: Timestamp(0, 0) }
            )
            UiState.Success(sorted)
        }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing tasks", rootError)
            emit(UiState.Error(rootError.localizedMessage ?: "Failed to load your tasks."))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = UiState.Loading
        )

    val settingsState: StateFlow<AppSettings> = preferencesRepository.settingsFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = AppSettings()
        )

    val savedUserApiKey: StateFlow<String> = keyStore.userApiKey

    private val _voiceState = MutableStateFlow<VoiceCaptureState>(VoiceCaptureState.Idle)
    val voiceState: StateFlow<VoiceCaptureState> = _voiceState.asStateFlow()

    private val _selectedFilter = MutableStateFlow(TaskFilter.ALL)
    val selectedFilter: StateFlow<TaskFilter> = _selectedFilter.asStateFlow()

    private val _selectedCategory = MutableStateFlow<TaskCategory?>(null)
    val selectedCategory: StateFlow<TaskCategory?> = _selectedCategory.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _speakEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val speakEvents: SharedFlow<String> = _speakEvents.asSharedFlow()

    private val _toastEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val toastEvents: SharedFlow<String> = _toastEvents.asSharedFlow()

    fun getApiKeySource(): ApiKeySource = keyStore.currentKeySource()

    fun saveGeminiApiKey(rawKey: String) {
        val cleaned = rawKey.trim()
        if (cleaned.isEmpty()) {
            keyStore.clearUserApiKey()
            _toastEvents.tryEmit("Pass Key cleared.")
            return
        }
        keyStore.saveUserApiKey(cleaned)
        if (_voiceState.value is VoiceCaptureState.Error) {
            _voiceState.value = VoiceCaptureState.Idle
        }
        _toastEvents.tryEmit("Pass Key saved on this device.")
    }

    fun clearGeminiApiKey() {
        keyStore.clearUserApiKey()
        _toastEvents.tryEmit("Pass Key cleared.")
    }

    fun setRecordingState() {
        _voiceState.value = VoiceCaptureState.Recording
    }

    fun resetVoiceState() {
        _voiceState.value = VoiceCaptureState.Idle
    }

    fun setVoiceError(message: String, isApiKeyIssue: Boolean = false) {
        _voiceState.value = VoiceCaptureState.Error(message = message, isApiKeyIssue = isApiKeyIssue)
        _toastEvents.tryEmit(message)
    }

    fun showToast(message: String) {
        _toastEvents.tryEmit(message)
    }

    fun selectFilter(filter: TaskFilter) {
        _selectedFilter.value = filter
    }

    fun selectCategory(category: TaskCategory?) {
        _selectedCategory.value = category
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun processAudioBytes(
        bytes: ByteArray,
        onTaskScheduled: (TodoTask) -> Unit
    ) {
        viewModelScope.launch {
            _voiceState.value = VoiceCaptureState.Processing
            try {
                val completed = withTimeoutOrNull(VOICE_PROCESSING_TIMEOUT_MS) {
                    val activeTasks = (tasksState.value as? UiState.Success)?.data
                        ?.filter { !it.completed }
                        .orEmpty()

                    val parseResult = voiceParser.parseAudioTask(bytes, activeTasks)
                    parseResult.fold(
                        onSuccess = { parsed -> handleParsedAction(parsed, activeTasks, onTaskScheduled) },
                        onFailure = { error ->
                            val message = error.message ?: "Could not understand audio. Please try again."
                            setVoiceError(
                                message = message,
                                isApiKeyIssue = error is ApiKeyRequiredException
                            )
                        }
                    )
                }
                if (completed == null && _voiceState.value is VoiceCaptureState.Processing) {
                    Log.w(TAG, "Voice processing timed out after ${VOICE_PROCESSING_TIMEOUT_MS}ms")
                    setVoiceError("Task processing took too long. Your task may still be saved — check your list.")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Voice processing failed", e)
                setVoiceError(e.localizedMessage ?: "Something went wrong. Please try again.")
            } finally {
                if (_voiceState.value is VoiceCaptureState.Processing) {
                    _voiceState.value = VoiceCaptureState.Idle
                }
            }
        }
    }

    fun processTypedAiTask(
        text: String,
        onTaskScheduled: (TodoTask) -> Unit
    ) {
        viewModelScope.launch {
            _voiceState.value = VoiceCaptureState.Processing
            try {
                val completed = withTimeoutOrNull(VOICE_PROCESSING_TIMEOUT_MS) {
                    val activeTasks = (tasksState.value as? UiState.Success)?.data
                        ?.filter { !it.completed }
                        .orEmpty()

                    val parseResult = voiceParser.parseTextTask(text, activeTasks)
                    parseResult.fold(
                        onSuccess = { parsed -> handleParsedAction(parsed, activeTasks, onTaskScheduled) },
                        onFailure = { error ->
                            val message = error.message ?: "Could not parse task. Please try again."
                            setVoiceError(
                                message = message,
                                isApiKeyIssue = error is ApiKeyRequiredException
                            )
                        }
                    )
                }
                if (completed == null && _voiceState.value is VoiceCaptureState.Processing) {
                    Log.w(TAG, "Typed AI task processing timed out after ${VOICE_PROCESSING_TIMEOUT_MS}ms")
                    setVoiceError("Task processing took too long. Your task may still be saved — check your list.")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Voice processing failed", e)
                setVoiceError(e.localizedMessage ?: "Something went wrong. Please try again.")
            } finally {
                if (_voiceState.value is VoiceCaptureState.Processing) {
                    _voiceState.value = VoiceCaptureState.Idle
                }
            }
        }
    }

    private suspend fun handleParsedAction(
        parsed: ParsedVoiceAction,
        activeTasks: List<TodoTask>,
        onTaskScheduled: (TodoTask) -> Unit
    ) {
        if (parsed.intent == VoiceIntent.COMPLETE_TASK && !parsed.matchedTaskId.isNullOrBlank()) {
            val match = activeTasks.firstOrNull { it.id == parsed.matchedTaskId }
            if (match != null) {
                repository.markCompletedOrAdvance(match).fold(
                    onSuccess = { updated ->
                        try { onTaskScheduled(updated) } catch (e: Exception) { Log.w(TAG, "onTaskScheduled callback failed", e) }
                        val confirmation = parsed.spokenConfirmation.ifBlank {
                            "Nice! Marked \"${match.title}\" as completed."
                        }
                        _voiceState.value = VoiceCaptureState.Confirmed(
                            transcript = parsed.originalTranscript,
                            confirmationText = confirmation,
                            taskTitle = match.title,
                            category = match.taskCategory,
                            priority = match.taskPriority,
                            recurrence = match.taskRecurrence,
                            alertMode = match.taskAlertMode,
                            dueAtMillis = updated.dueAtMillis,
                            wasCompletionIntent = true
                        )
                        if (settingsState.value.voiceConfirmationEnabled) {
                            _speakEvents.tryEmit(confirmation)
                        }
                    },
                    onFailure = { err ->
                        setVoiceError(err.localizedMessage ?: "Failed to update task.")
                    }
                )
                return
            }
        }

        val defaultAlertMode = settingsState.value.defaultAlertMode
        repository.addTask(
            title = parsed.title,
            originalTranscript = parsed.originalTranscript,
            spokenConfirmation = parsed.spokenConfirmation,
            category = parsed.category,
            priority = parsed.priority,
            recurrence = parsed.recurrence,
            alertMode = defaultAlertMode,
            dueAtMillis = parsed.dueAtMillis
        ).fold(
            onSuccess = { saved ->
                try { onTaskScheduled(saved) } catch (e: Exception) { Log.w(TAG, "onTaskScheduled callback failed", e) }
                _voiceState.value = VoiceCaptureState.Confirmed(
                    transcript = parsed.originalTranscript,
                    confirmationText = parsed.spokenConfirmation,
                    taskTitle = saved.title,
                    category = saved.taskCategory,
                    priority = saved.taskPriority,
                    recurrence = saved.taskRecurrence,
                    alertMode = saved.taskAlertMode,
                    dueAtMillis = saved.dueAtMillis,
                    wasCompletionIntent = false
                )
                if (settingsState.value.voiceConfirmationEnabled) {
                    _speakEvents.tryEmit(parsed.spokenConfirmation)
                }
            },
            onFailure = { err ->
                setVoiceError(err.localizedMessage ?: "Failed to save task.")
            }
        )
    }

    fun addManualTask(
        title: String,
        category: TaskCategory,
        priority: TaskPriority,
        recurrence: TaskRecurrence,
        alertMode: TaskAlertMode,
        dueAtMillis: Long?,
        onTaskScheduled: (TodoTask) -> Unit
    ) {
        viewModelScope.launch {
            val confirmation = "Got it, saved \"$title\"."
            repository.addTask(
                title = title,
                originalTranscript = title,
                spokenConfirmation = confirmation,
                category = category,
                priority = priority,
                recurrence = recurrence,
                alertMode = alertMode,
                dueAtMillis = dueAtMillis
            ).fold(
                onSuccess = { saved ->
                    onTaskScheduled(saved)
                    _toastEvents.tryEmit("Task saved: ${saved.title}")
                    if (settingsState.value.voiceConfirmationEnabled) {
                        _speakEvents.tryEmit(confirmation)
                    }
                },
                onFailure = { err ->
                    _toastEvents.tryEmit(err.localizedMessage ?: "Failed to save task.")
                }
            )
        }
    }

    fun updateTaskDetails(
        task: TodoTask,
        title: String,
        category: TaskCategory,
        priority: TaskPriority,
        recurrence: TaskRecurrence,
        alertMode: TaskAlertMode,
        dueAtMillis: Long?,
        onTaskScheduled: (TodoTask) -> Unit
    ) {
        viewModelScope.launch {
            repository.updateTaskDetails(
                task = task,
                title = title,
                category = category,
                priority = priority,
                recurrence = recurrence,
                alertMode = alertMode,
                dueAtMillis = dueAtMillis,
                completed = task.completed
            ).fold(
                onSuccess = { updated ->
                    onTaskScheduled(updated)
                    _toastEvents.tryEmit("Task updated.")
                },
                onFailure = { err ->
                    _toastEvents.tryEmit(err.localizedMessage ?: "Failed to update task.")
                }
            )
        }
    }

    fun updateTaskAlertMode(
        task: TodoTask,
        alertMode: TaskAlertMode,
        onTaskScheduled: (TodoTask) -> Unit
    ) {
        if (task.taskAlertMode == alertMode) return
        viewModelScope.launch {
            repository.updateAlertMode(task, alertMode).fold(
                onSuccess = { updated ->
                    onTaskScheduled(updated)
                    _toastEvents.tryEmit("Alert switched to ${alertMode.badgeLabel}.")
                },
                onFailure = { err ->
                    _toastEvents.tryEmit(err.localizedMessage ?: "Failed to change alert mode.")
                }
            )
        }
    }

    fun toggleComplete(
        task: TodoTask,
        onTaskUpdated: (TodoTask) -> Unit
    ) {
        viewModelScope.launch {
            repository.toggleComplete(task).fold(
                onSuccess = { updated ->
                    onTaskUpdated(updated)
                    if (!task.completed && task.taskRecurrence != TaskRecurrence.NONE) {
                        _toastEvents.tryEmit("${task.taskRecurrence.label} reminder rescheduled for next occurrence.")
                    }
                },
                onFailure = { err ->
                    _toastEvents.tryEmit(err.localizedMessage ?: "Could not update task.")
                }
            )
        }
    }

    fun snoozeTask(
        task: TodoTask,
        delayMinutes: Long,
        label: String,
        onTaskScheduled: (TodoTask) -> Unit
    ) {
        viewModelScope.launch {
            repository.snoozeTask(task, delayMinutes).fold(
                onSuccess = { updated ->
                    onTaskScheduled(updated)
                    _toastEvents.tryEmit("Reminder snoozed for $label.")
                },
                onFailure = { err ->
                    _toastEvents.tryEmit(err.localizedMessage ?: "Could not snooze reminder.")
                }
            )
        }
    }

    fun deleteTask(
        task: TodoTask,
        onTaskDeleted: (String) -> Unit
    ) {
        viewModelScope.launch {
            repository.deleteTask(task.id).fold(
                onSuccess = {
                    onTaskDeleted(task.id)
                    _toastEvents.tryEmit("Task deleted.")
                },
                onFailure = { err ->
                    _toastEvents.tryEmit(err.localizedMessage ?: "Could not delete task.")
                }
            )
        }
    }

    fun setDefaultAlertMode(mode: TaskAlertMode) {
        viewModelScope.launch {
            preferencesRepository.setDefaultAlertMode(mode)
        }
    }

    fun setVoiceConfirmationEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setVoiceConfirmationEnabled(enabled)
        }
    }

    fun setMorningSummaryEnabled(enabled: Boolean, onScheduleChanged: (AppSettings) -> Unit) {
        viewModelScope.launch {
            preferencesRepository.setMorningSummaryEnabled(enabled)
            onScheduleChanged(settingsState.value.copy(morningSummaryEnabled = enabled))
        }
    }

    fun setMorningSummaryTime(hour: Int, minute: Int, onScheduleChanged: (AppSettings) -> Unit) {
        viewModelScope.launch {
            preferencesRepository.setMorningSummaryTime(hour, minute)
            onScheduleChanged(
                settingsState.value.copy(
                    morningSummaryHour = hour,
                    morningSummaryMinute = minute
                )
            )
        }
    }

    private companion object {
        const val TAG = "MainViewModel"
        const val VOICE_PROCESSING_TIMEOUT_MS = 20_000L
    }
}
