package com.example.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.credentials.CredentialManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.R
import com.example.ai.VoiceTaskParser
import com.example.audio.VoiceRecorder
import com.example.audio.VoiceSpeaker
import com.example.data.GeminiKeyStore
import com.example.data.PreferencesRepository
import com.example.data.TaskAlertMode
import com.example.data.TaskCategory
import com.example.data.TaskRepository
import com.example.data.TodoTask
import com.example.notifications.NotificationHelper
import com.example.notifications.ReminderScheduler
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(currentUserId: String) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val viewModel: MainViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                val keyStore = GeminiKeyStore(app)
                MainViewModel(
                    repository = TaskRepository(db),
                    preferencesRepository = PreferencesRepository(app),
                    keyStore = keyStore,
                    voiceParser = VoiceTaskParser(app, keyStore),
                    currentUserId = currentUserId
                )
            }
        }
    )

    val tasksState by viewModel.tasksState.collectAsStateWithLifecycle()
    val settings by viewModel.settingsState.collectAsStateWithLifecycle()
    val savedUserApiKey by viewModel.savedUserApiKey.collectAsStateWithLifecycle()
    val voiceState by viewModel.voiceState.collectAsStateWithLifecycle()
    val selectedFilter by viewModel.selectedFilter.collectAsStateWithLifecycle()
    val selectedCategory by viewModel.selectedCategory.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()

    val recorder = remember(context) { VoiceRecorder(context) }
    val speaker = remember(context) { VoiceSpeaker(context) }
    val amplitude by recorder.amplitude.collectAsStateWithLifecycle()
    val elapsedSeconds by recorder.elapsedSeconds.collectAsStateWithLifecycle()

    var showEditorSheet by remember { mutableStateOf(false) }
    var editingTask by remember { mutableStateOf<TodoTask?>(null) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var isSearchOpen by remember { mutableStateOf(false) }

    var hasAudioPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        )
    }
    var hasNotificationPermission by remember {
        mutableStateOf(NotificationHelper.hasNotificationPermission(context))
    }
    var canScheduleExactAlarms by remember {
        mutableStateOf(ReminderScheduler.canScheduleExactAlarms(context))
    }

    val openExactAlarmSettings = remember(context) {
        {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val intent = Intent(
                    Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                    Uri.fromParts("package", context.packageName, null)
                )
                runCatching { context.startActivity(intent) }.onFailure {
                    context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM))
                }
            }
        }
    }

    val startRecordingAction = remember(recorder, viewModel, scope) {
        {
            speaker.stop()
            val result = recorder.startRecording(scope)
            if (result.isSuccess) {
                viewModel.setRecordingState()
            } else {
                viewModel.setVoiceError(
                    result.exceptionOrNull()?.localizedMessage
                        ?: "Could not start the microphone. Please check audio permissions."
                )
            }
        }
    }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasAudioPermission = granted
        if (granted) {
            startRecordingAction()
        } else {
            viewModel.setVoiceError(
                "Microphone permission is required to record voice reminders. Please allow Microphone access."
            )
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotificationPermission = granted
        if (!granted) {
            viewModel.showToast("Notification permission denied. Enable notifications to receive scheduled alerts.")
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasAudioPermission = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
                hasNotificationPermission = NotificationHelper.hasNotificationPermission(context)
                canScheduleExactAlarms = ReminderScheduler.canScheduleExactAlarms(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            recorder.cancelRecording()
            speaker.shutdown()
        }
    }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotificationPermission) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.speakEvents.collect { phrase ->
            speaker.speak(phrase)
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.toastEvents.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    LaunchedEffect(tasksState) {
        val loaded = (tasksState as? UiState.Success)?.data ?: return@LaunchedEffect
        ReminderScheduler.syncTaskReminders(context, loaded)
    }

    LaunchedEffect(settings.morningSummaryEnabled, settings.morningSummaryHour, settings.morningSummaryMinute) {
        ReminderScheduler.scheduleMorningSummary(
            context = context,
            enabled = settings.morningSummaryEnabled,
            hour = settings.morningSummaryHour,
            minute = settings.morningSummaryMinute
        )
    }

    BackHandler(enabled = isSearchOpen) {
        isSearchOpen = false
        viewModel.updateSearchQuery("")
    }

    val allTasks = (tasksState as? UiState.Success)?.data.orEmpty()
    val pendingTasks = remember(allTasks) { allTasks.filter { !it.completed } }

    val filteredTasks = remember(allTasks, selectedFilter, selectedCategory, searchQuery) {
        allTasks.filter { task ->
            val matchesFilter = when (selectedFilter) {
                TaskFilter.ALL -> true
                TaskFilter.TODAY -> !task.completed && isDueToday(task.dueAtMillis)
                TaskFilter.URGENT -> !task.completed && (task.taskPriority.rank >= 2)
                TaskFilter.RECURRING -> task.taskRecurrence.name != "NONE"
                TaskFilter.DONE -> task.completed
            }
            val matchesCategory = selectedCategory == null || task.taskCategory == selectedCategory
            val q = searchQuery.trim()
            val matchesQuery = q.isEmpty() ||
                task.title.contains(q, ignoreCase = true) ||
                task.originalTranscript.contains(q, ignoreCase = true) ||
                task.taskCategory.label.contains(q, ignoreCase = true) ||
                task.taskAlertMode.badgeLabel.contains(q, ignoreCase = true)
            matchesFilter && matchesCategory && matchesQuery
        }
    }

    val handleMicClick: () -> Unit = {
        if (voiceState is VoiceCaptureState.Recording) {
            val stopResult = recorder.stopAndReadBytes()
            stopResult.fold(
                onSuccess = { bytes ->
                    viewModel.processAudioBytes(bytes) { saved ->
                        if (saved.completed) {
                            ReminderScheduler.cancelTaskReminder(context, saved.id)
                        } else {
                            ReminderScheduler.scheduleTaskReminder(context, saved)
                        }
                    }
                },
                onFailure = { err ->
                    viewModel.setVoiceError(err.localizedMessage ?: "Could not capture audio. Please try again.")
                }
            )
        } else {
            val micGranted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            hasAudioPermission = micGranted
            if (micGranted) {
                startRecordingAction()
            } else {
                audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = "Voice-First Smart Reminders",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            isSearchOpen = !isSearchOpen
                            if (!isSearchOpen) viewModel.updateSearchQuery("")
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("search_toggle_button")
                    ) {
                        Icon(
                            imageVector = if (isSearchOpen) Icons.Rounded.Close else Icons.Rounded.Search,
                            contentDescription = "Search tasks"
                        )
                    }
                    IconButton(
                        onClick = { showSettingsSheet = true },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = "Open settings"
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            val isWideScreen = maxWidth >= 720.dp

            if (isWideScreen) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 24.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(20.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .weight(0.45f)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        VoiceCaptureHeroStage(
                            voiceState = voiceState,
                            amplitude = amplitude,
                            elapsedSeconds = elapsedSeconds,
                            onMicClick = handleMicClick,
                            onCancelRecording = {
                                recorder.cancelRecording()
                                viewModel.resetVoiceState()
                            },
                            onSubmitTypedAiTask = { text ->
                                viewModel.processTypedAiTask(text) { saved ->
                                    if (saved.completed) {
                                        ReminderScheduler.cancelTaskReminder(context, saved.id)
                                    } else {
                                        ReminderScheduler.scheduleTaskReminder(context, saved)
                                    }
                                }
                            },
                            onManualAddClick = {
                                editingTask = null
                                showEditorSheet = true
                            }
                        )
                        if (!hasNotificationPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            NotificationPermissionBanner {
                                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        }
                        if (!canScheduleExactAlarms && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            ExactAlarmPermissionBanner(onRequestExactAlarmSettings = openExactAlarmSettings)
                        }
                        AiConfirmationBanner(
                            voiceState = voiceState,
                            onReplaySpeech = { speaker.speak(it) },
                            onOpenSettings = { showSettingsSheet = true },
                            onDismiss = { viewModel.resetVoiceState() }
                        )
                        MorningBriefingCard(
                            pendingTasks = pendingTasks,
                            morningSummaryHour = settings.morningSummaryHour,
                            morningSummaryMinute = settings.morningSummaryMinute,
                            onTestMorningNotification = {
                                NotificationHelper.showMorningSummary(context, pendingTasks)
                            }
                        )
                    }

                    TaskFeedColumn(
                        tasksState = tasksState,
                        filteredTasks = filteredTasks,
                        isSearchOpen = isSearchOpen,
                        searchQuery = searchQuery,
                        selectedFilter = selectedFilter,
                        selectedCategory = selectedCategory,
                        onSearchQueryChange = viewModel::updateSearchQuery,
                        onSelectFilter = viewModel::selectFilter,
                        onSelectCategory = viewModel::selectCategory,
                        onToggleComplete = { task ->
                            viewModel.toggleComplete(task) { updated ->
                                if (updated.completed) {
                                    ReminderScheduler.cancelTaskReminder(context, updated.id)
                                } else {
                                    ReminderScheduler.scheduleTaskReminder(context, updated)
                                }
                            }
                        },
                        onChangeAlertMode = { task, mode ->
                            viewModel.updateTaskAlertMode(task, mode) { updated ->
                                if (!updated.completed && updated.dueAtMillis != null) {
                                    ReminderScheduler.scheduleTaskReminder(context, updated)
                                }
                            }
                        },
                        onSnooze = { task, mins, label ->
                            viewModel.snoozeTask(task, mins, label) { updated ->
                                ReminderScheduler.scheduleTaskReminder(context, updated)
                            }
                        },
                        onEdit = { task ->
                            editingTask = task
                            showEditorSheet = true
                        },
                        onDelete = { task ->
                            viewModel.deleteTask(task) { deletedId ->
                                ReminderScheduler.cancelTaskReminder(context, deletedId)
                            }
                        },
                        modifier = Modifier.weight(0.55f)
                    )
                }
            } else {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.TopCenter
                ) {
                    LazyColumn(
                        modifier = Modifier
                            .widthIn(max = 620.dp)
                            .fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (isSearchOpen) {
                            item {
                                OutlinedTextField(
                                    value = searchQuery,
                                    onValueChange = viewModel::updateSearchQuery,
                                    placeholder = { Text("Search tasks or categories…") },
                                    singleLine = true,
                                    shape = RoundedCornerShape(16.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("search_input")
                                )
                            }
                        }

                        if (!hasNotificationPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            item {
                                NotificationPermissionBanner {
                                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            }
                        }

                        if (!canScheduleExactAlarms && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            item {
                                ExactAlarmPermissionBanner(onRequestExactAlarmSettings = openExactAlarmSettings)
                            }
                        }

                        item {
                            VoiceCaptureHeroStage(
                                voiceState = voiceState,
                                amplitude = amplitude,
                                elapsedSeconds = elapsedSeconds,
                                onMicClick = handleMicClick,
                                onCancelRecording = {
                                    recorder.cancelRecording()
                                    viewModel.resetVoiceState()
                                },
                                onSubmitTypedAiTask = { text ->
                                    viewModel.processTypedAiTask(text) { saved ->
                                        if (saved.completed) {
                                            ReminderScheduler.cancelTaskReminder(context, saved.id)
                                        } else {
                                            ReminderScheduler.scheduleTaskReminder(context, saved)
                                        }
                                    }
                                },
                                onManualAddClick = {
                                    editingTask = null
                                    showEditorSheet = true
                                }
                            )
                        }

                        item {
                            AiConfirmationBanner(
                                voiceState = voiceState,
                                onReplaySpeech = { speaker.speak(it) },
                                onOpenSettings = { showSettingsSheet = true },
                                onDismiss = { viewModel.resetVoiceState() }
                            )
                        }

                        item {
                            MorningBriefingCard(
                                pendingTasks = pendingTasks,
                                morningSummaryHour = settings.morningSummaryHour,
                                morningSummaryMinute = settings.morningSummaryMinute,
                                onTestMorningNotification = {
                                    NotificationHelper.showMorningSummary(context, pendingTasks)
                                }
                            )
                        }

                        item {
                            FilterRows(
                                selectedFilter = selectedFilter,
                                selectedCategory = selectedCategory,
                                onSelectFilter = viewModel::selectFilter,
                                onSelectCategory = viewModel::selectCategory
                            )
                        }

                        when (tasksState) {
                            is UiState.Loading -> {
                                item {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(32.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        CircularProgressIndicator()
                                    }
                                }
                            }

                            is UiState.Error -> {
                                item {
                                    Surface(
                                        color = MaterialTheme.colorScheme.error.copy(alpha = 0.12f),
                                        shape = RoundedCornerShape(16.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = (tasksState as UiState.Error).message,
                                            color = MaterialTheme.colorScheme.error,
                                            style = MaterialTheme.typography.bodyMedium,
                                            modifier = Modifier.padding(16.dp)
                                        )
                                    }
                                }
                            }

                            is UiState.Success -> {
                                if (filteredTasks.isEmpty()) {
                                    item { EmptyTasksState() }
                                } else {
                                    items(filteredTasks, key = { it.id }) { task ->
                                        TaskItemCard(
                                            task = task,
                                            onToggleComplete = {
                                                viewModel.toggleComplete(task) { updated ->
                                                    if (updated.completed) {
                                                        ReminderScheduler.cancelTaskReminder(context, updated.id)
                                                    } else {
                                                        ReminderScheduler.scheduleTaskReminder(context, updated)
                                                    }
                                                }
                                            },
                                            onChangeAlertMode = { mode ->
                                                viewModel.updateTaskAlertMode(task, mode) { updated ->
                                                    if (!updated.completed && updated.dueAtMillis != null) {
                                                        ReminderScheduler.scheduleTaskReminder(context, updated)
                                                    }
                                                }
                                            },
                                            onSnooze10Min = {
                                                viewModel.snoozeTask(task, 10L, "10 min") { updated ->
                                                    ReminderScheduler.scheduleTaskReminder(context, updated)
                                                }
                                            },
                                            onSnooze1Hour = {
                                                viewModel.snoozeTask(task, 60L, "1 hour") { updated ->
                                                    ReminderScheduler.scheduleTaskReminder(context, updated)
                                                }
                                            },
                                            onSnoozeTomorrow = {
                                                viewModel.snoozeTask(task, 24 * 60L, "Tomorrow") { updated ->
                                                    ReminderScheduler.scheduleTaskReminder(context, updated)
                                                }
                                            },
                                            onEdit = {
                                                editingTask = task
                                                showEditorSheet = true
                                            },
                                            onDelete = {
                                                viewModel.deleteTask(task) { deletedId ->
                                                    ReminderScheduler.cancelTaskReminder(context, deletedId)
                                                }
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        item { Spacer(modifier = Modifier.navigationBarsPadding().height(16.dp)) }
                    }
                }
            }
        }
    }

    if (showEditorSheet) {
        TaskEditorSheet(
            existingTask = editingTask,
            defaultAlertMode = settings.defaultAlertMode,
            onDismiss = { showEditorSheet = false },
            onSave = { title, category, priority, recurrence, alertMode, dueAtMillis ->
                val current = editingTask
                showEditorSheet = false
                if (current == null) {
                    viewModel.addManualTask(title, category, priority, recurrence, alertMode, dueAtMillis) { saved ->
                        ReminderScheduler.scheduleTaskReminder(context, saved)
                    }
                } else {
                    viewModel.updateTaskDetails(current, title, category, priority, recurrence, alertMode, dueAtMillis) { updated ->
                        if (updated.completed || updated.dueAtMillis == null) {
                            ReminderScheduler.cancelTaskReminder(context, updated.id)
                        } else {
                            ReminderScheduler.scheduleTaskReminder(context, updated)
                        }
                    }
                }
            }
        )
    }

    if (showSettingsSheet) {
        val credentialManager = remember(context) { CredentialManager.create(context) }
        SettingsSheet(
            userEmail = Firebase.auth.currentUser?.email,
            settings = settings,
            savedUserApiKey = savedUserApiKey,
            canScheduleExactAlarms = canScheduleExactAlarms,
            onSelectDefaultAlertMode = viewModel::setDefaultAlertMode,
            onTestAlertVolume = { mode ->
                NotificationHelper.previewAlertMode(context, mode)
                viewModel.showToast("Testing ${mode.settingsLabel}")
            },
            onSaveGeminiApiKey = viewModel::saveGeminiApiKey,
            onToggleVoiceConfirmation = viewModel::setVoiceConfirmationEnabled,
            onToggleMorningSummary = { enabled ->
                viewModel.setMorningSummaryEnabled(enabled) { updated ->
                    ReminderScheduler.scheduleMorningSummary(
                        context,
                        updated.morningSummaryEnabled,
                        updated.morningSummaryHour,
                        updated.morningSummaryMinute
                    )
                }
            },
            onChangeMorningTime = { hour, minute ->
                viewModel.setMorningSummaryTime(hour, minute) { updated ->
                    ReminderScheduler.scheduleMorningSummary(
                        context,
                        updated.morningSummaryEnabled,
                        updated.morningSummaryHour,
                        updated.morningSummaryMinute
                    )
                }
            },
            onTestMorningSummary = {
                NotificationHelper.showMorningSummary(context, pendingTasks)
            },
            onRequestExactAlarmSettings = openExactAlarmSettings,
            onSignOut = {
                showSettingsSheet = false
                speaker.stop()
                signOutUser(credentialManager, scope)
            },
            onDismiss = { showSettingsSheet = false }
        )
    }
}

@Composable
private fun TaskFeedColumn(
    tasksState: UiState<List<TodoTask>>,
    filteredTasks: List<TodoTask>,
    isSearchOpen: Boolean,
    searchQuery: String,
    selectedFilter: TaskFilter,
    selectedCategory: TaskCategory?,
    onSearchQueryChange: (String) -> Unit,
    onSelectFilter: (TaskFilter) -> Unit,
    onSelectCategory: (TaskCategory?) -> Unit,
    onToggleComplete: (TodoTask) -> Unit,
    onChangeAlertMode: (TodoTask, TaskAlertMode) -> Unit,
    onSnooze: (TodoTask, Long, String) -> Unit,
    onEdit: (TodoTask) -> Unit,
    onDelete: (TodoTask) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier.fillMaxHeight(),
        contentPadding = PaddingValues(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (isSearchOpen) {
            item {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = onSearchQueryChange,
                    placeholder = { Text("Search tasks or categories…") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        item {
            FilterRows(
                selectedFilter = selectedFilter,
                selectedCategory = selectedCategory,
                onSelectFilter = onSelectFilter,
                onSelectCategory = onSelectCategory
            )
        }

        when (tasksState) {
            is UiState.Loading -> item {
                Box(modifier = Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            is UiState.Error -> item {
                Text(
                    text = tasksState.message,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(12.dp)
                )
            }
            is UiState.Success -> {
                if (filteredTasks.isEmpty()) {
                    item { EmptyTasksState() }
                } else {
                    items(filteredTasks, key = { it.id }) { task ->
                        TaskItemCard(
                            task = task,
                            onToggleComplete = { onToggleComplete(task) },
                            onChangeAlertMode = { mode -> onChangeAlertMode(task, mode) },
                            onSnooze10Min = { onSnooze(task, 10L, "10 min") },
                            onSnooze1Hour = { onSnooze(task, 60L, "1 hour") },
                            onSnoozeTomorrow = { onSnooze(task, 24 * 60L, "Tomorrow") },
                            onEdit = { onEdit(task) },
                            onDelete = { onDelete(task) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FilterRows(
    selectedFilter: TaskFilter,
    selectedCategory: TaskCategory?,
    onSelectFilter: (TaskFilter) -> Unit,
    onSelectCategory: (TaskCategory?) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(TaskFilter.entries) { filter ->
                FilterChip(
                    selected = selectedFilter == filter,
                    onClick = { onSelectFilter(filter) },
                    label = { Text(filter.label) }
                )
            }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                FilterChip(
                    selected = selectedCategory == null,
                    onClick = { onSelectCategory(null) },
                    label = { Text("All Categories") }
                )
            }
            items(TaskCategory.entries) { cat ->
                FilterChip(
                    selected = selectedCategory == cat,
                    onClick = { onSelectCategory(if (selectedCategory == cat) null else cat) },
                    label = { Text(cat.shortLabel) }
                )
            }
        }
    }
}

@Composable
private fun NotificationPermissionBanner(onRequestPermission: () -> Unit) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.NotificationsActive,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = "Allow notifications so RemindMe2 can send scheduled alerts on time.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick = onRequestPermission,
                modifier = Modifier.testTag("allow_notifications_button")
            ) {
                Text("Allow")
            }
        }
    }
}

@Composable
private fun ExactAlarmPermissionBanner(onRequestExactAlarmSettings: () -> Unit) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.Alarm,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = "Enable Alarms & Reminders so background alerts fire on the exact minute.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick = onRequestExactAlarmSettings,
                modifier = Modifier.testTag("allow_exact_alarms_button")
            ) {
                Text("Enable")
            }
        }
    }
}

@Composable
private fun EmptyTasksState() {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Mic,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(44.dp)
            )
            Text(
                text = "No tasks yet",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "Tap the Speak button above and say something like:\n\"Remind me to call the doctor tomorrow at 9 AM\"",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}
