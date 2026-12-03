package com.example.data

import android.content.Context
import android.util.Log
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.util.Calendar

class TaskRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String {
        return auth.currentUser?.uid?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Please sign in with Google first.")
    }

    fun observeTasks(userId: String): Flow<List<TodoTask>> = flow {
        require(userId.isNotBlank()) { "User ID must not be blank." }
        val path = "users/$userId/tasks"
        emitAll(
            db.collection("users").document(userId).collection("tasks")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        TodoTask::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun getPendingTasksOnce(userId: String): Result<List<TodoTask>> {
        val path = "users/$userId/tasks"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch." }
            val snapshot = db.collection("users").document(uid).collection("tasks").get().await()
            val tasks = snapshot.toObjects(
                TodoTask::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
            ).filter { !it.completed }
            Result.success(tasks)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, path)
            Result.failure(e)
        }
    }

    suspend fun getTask(userId: String, taskId: String): TodoTask? {
        return try {
            val snapshot = db.collection("users").document(userId)
                .collection("tasks").document(taskId)
                .get()
                .await()
            snapshot.toObject(
                TodoTask::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, "users/$userId/tasks/$taskId")
            null
        }
    }

    suspend fun addTask(
        title: String,
        originalTranscript: String,
        spokenConfirmation: String,
        category: TaskCategory,
        priority: TaskPriority,
        recurrence: TaskRecurrence,
        alertMode: TaskAlertMode,
        dueAtMillis: Long?
    ): Result<TodoTask> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/tasks"
        return try {
            val uid = requireUserId()
            val cleanTitle = title.trim().take(160)
            require(cleanTitle.isNotEmpty()) { "Task title cannot be empty." }
            val cleanTranscript = originalTranscript.trim().take(600)
            val cleanConfirmation = spokenConfirmation.trim().take(300)
            val validDue = dueAtMillis?.takeIf { it > 0L }

            val docRef = db.collection("users").document(uid).collection("tasks").document()
            docPath = docRef.path

            val payload = mapOf(
                "userId" to uid,
                "title" to cleanTitle,
                "originalTranscript" to cleanTranscript,
                "spokenConfirmation" to cleanConfirmation,
                "category" to category.name,
                "priority" to priority.name,
                "recurrence" to recurrence.name,
                "alertMode" to alertMode.name,
                "completed" to false,
                "dueAtMillis" to validDue,
                "snoozeCount" to 0L,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }

            val serverAcked = withTimeoutOrNull(FIRESTORE_WRITE_TIMEOUT_MS) {
                docRef.set(payload).await()
                true
            } ?: false
            if (!serverAcked) {
                Log.w(TAG, "addTask: server ack timed out after ${FIRESTORE_WRITE_TIMEOUT_MS}ms — local write accepted")
            }

            Result.success(
                TodoTask(
                    id = docRef.id,
                    userId = uid,
                    title = cleanTitle,
                    originalTranscript = cleanTranscript,
                    spokenConfirmation = cleanConfirmation,
                    category = category.name,
                    priority = priority.name,
                    recurrence = recurrence.name,
                    alertMode = alertMode.name,
                    completed = false,
                    dueAtMillis = validDue,
                    snoozeCount = 0L
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun toggleComplete(task: TodoTask): Result<TodoTask> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/tasks/${task.id}"
        return try {
            val uid = requireUserId()
            require(task.id.isNotBlank()) { "Task ID missing." }
            val docRef = db.collection("users").document(uid).collection("tasks").document(task.id)
            docPath = docRef.path

            // If marking an active recurring task complete, advance dueAtMillis to the next recurrence
            if (!task.completed && task.taskRecurrence != TaskRecurrence.NONE) {
                val nextDue = computeNextOccurrenceMillis(task.dueAtMillis, task.taskRecurrence)
                val serverAcked = withTimeoutOrNull(FIRESTORE_WRITE_TIMEOUT_MS) {
                    docRef.update(
                        mapOf(
                            "dueAtMillis" to nextDue,
                            "snoozeCount" to 0L,
                            "completed" to false,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                    true
                } ?: false
                if (!serverAcked) {
                    Log.w(TAG, "toggleComplete: server ack timed out — local write accepted")
                }
                Result.success(task.copy(dueAtMillis = nextDue, snoozeCount = 0L, completed = false))
            } else {
                val nextCompleted = !task.completed
                val serverAcked = withTimeoutOrNull(FIRESTORE_WRITE_TIMEOUT_MS) {
                    docRef.update(
                        mapOf(
                            "completed" to nextCompleted,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                    true
                } ?: false
                if (!serverAcked) {
                    Log.w(TAG, "toggleComplete: server ack timed out — local write accepted")
                }
                Result.success(task.copy(completed = nextCompleted))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun markCompletedOrAdvance(task: TodoTask): Result<TodoTask> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/tasks/${task.id}"
        return try {
            val uid = requireUserId()
            require(task.id.isNotBlank()) { "Task ID missing." }
            val docRef = db.collection("users").document(uid).collection("tasks").document(task.id)
            docPath = docRef.path

            if (task.taskRecurrence != TaskRecurrence.NONE) {
                val nextDue = computeNextOccurrenceMillis(task.dueAtMillis, task.taskRecurrence)
                val serverAcked = withTimeoutOrNull(FIRESTORE_WRITE_TIMEOUT_MS) {
                    docRef.update(
                        mapOf(
                            "dueAtMillis" to nextDue,
                            "snoozeCount" to 0L,
                            "completed" to false,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                    true
                } ?: false
                if (!serverAcked) {
                    Log.w(TAG, "markCompletedOrAdvance: server ack timed out — local write accepted")
                }
                Result.success(task.copy(dueAtMillis = nextDue, snoozeCount = 0L, completed = false))
            } else {
                val serverAcked = withTimeoutOrNull(FIRESTORE_WRITE_TIMEOUT_MS) {
                    docRef.update(
                        mapOf(
                            "completed" to true,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                    true
                } ?: false
                if (!serverAcked) {
                    Log.w(TAG, "markCompletedOrAdvance: server ack timed out — local write accepted")
                }
                Result.success(task.copy(completed = true))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun snoozeTask(task: TodoTask, delayMinutes: Long): Result<TodoTask> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/tasks/${task.id}"
        return try {
            val uid = requireUserId()
            require(task.id.isNotBlank()) { "Task ID missing." }
            val docRef = db.collection("users").document(uid).collection("tasks").document(task.id)
            docPath = docRef.path

            val newDueMillis = System.currentTimeMillis() + delayMinutes * 60_000L
            val nextSnoozeCount = (task.snoozeCount + 1L).coerceAtMost(500L)

            val serverAcked = withTimeoutOrNull(FIRESTORE_WRITE_TIMEOUT_MS) {
                docRef.update(
                    mapOf(
                        "dueAtMillis" to newDueMillis,
                        "snoozeCount" to nextSnoozeCount,
                        "completed" to false,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
                true
            } ?: false
            if (!serverAcked) {
                Log.w(TAG, "snoozeTask: server ack timed out — local write accepted")
            }

            Result.success(
                task.copy(
                    dueAtMillis = newDueMillis,
                    snoozeCount = nextSnoozeCount,
                    completed = false
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateAlertMode(
        task: TodoTask,
        alertMode: TaskAlertMode
    ): Result<TodoTask> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/tasks/${task.id}"
        return try {
            val uid = requireUserId()
            require(task.id.isNotBlank()) { "Task ID missing." }
            val docRef = db.collection("users").document(uid).collection("tasks").document(task.id)
            docPath = docRef.path

            val serverAcked = withTimeoutOrNull(FIRESTORE_WRITE_TIMEOUT_MS) {
                docRef.update(
                    mapOf(
                        "alertMode" to alertMode.name,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
                true
            } ?: false
            if (!serverAcked) {
                Log.w(TAG, "updateAlertMode: server ack timed out — local write accepted")
            }

            Result.success(task.copy(alertMode = alertMode.name))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateTaskDetails(
        task: TodoTask,
        title: String,
        category: TaskCategory,
        priority: TaskPriority,
        recurrence: TaskRecurrence,
        alertMode: TaskAlertMode,
        dueAtMillis: Long?,
        completed: Boolean
    ): Result<TodoTask> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/tasks/${task.id}"
        return try {
            val uid = requireUserId()
            require(task.id.isNotBlank()) { "Task ID missing." }
            val cleanTitle = title.trim().take(160)
            require(cleanTitle.isNotEmpty()) { "Task title cannot be empty." }
            val validDue = dueAtMillis?.takeIf { it > 0L }

            val docRef = db.collection("users").document(uid).collection("tasks").document(task.id)
            docPath = docRef.path

            val serverAcked = withTimeoutOrNull(FIRESTORE_WRITE_TIMEOUT_MS) {
                docRef.update(
                    mapOf(
                        "title" to cleanTitle,
                        "category" to category.name,
                        "priority" to priority.name,
                        "recurrence" to recurrence.name,
                        "alertMode" to alertMode.name,
                        "dueAtMillis" to validDue,
                        "completed" to completed,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
                true
            } ?: false
            if (!serverAcked) {
                Log.w(TAG, "updateTaskDetails: server ack timed out — local write accepted")
            }

            Result.success(
                task.copy(
                    title = cleanTitle,
                    category = category.name,
                    priority = priority.name,
                    recurrence = recurrence.name,
                    alertMode = alertMode.name,
                    dueAtMillis = validDue,
                    completed = completed
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteTask(taskId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/tasks/$taskId"
        return try {
            val uid = requireUserId()
            require(taskId.isNotBlank()) { "Task ID missing." }
            val docRef = db.collection("users").document(uid).collection("tasks").document(taskId)
            docPath = docRef.path
            val serverAcked = withTimeoutOrNull(FIRESTORE_WRITE_TIMEOUT_MS) {
                docRef.delete().await()
                true
            } ?: false
            if (!serverAcked) {
                Log.w(TAG, "deleteTask: server ack timed out — local delete accepted")
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    companion object {
        private const val TAG = "TaskRepository"
        private const val FIRESTORE_WRITE_TIMEOUT_MS = 4_000L

        fun computeNextOccurrenceMillis(currentDueMillis: Long?, recurrence: TaskRecurrence): Long {
            val now = System.currentTimeMillis()
            val base = currentDueMillis?.takeIf { it > 0L } ?: now
            val cal = Calendar.getInstance().apply { timeInMillis = base }
            val stepDays = if (recurrence == TaskRecurrence.WEEKLY) 7 else 1
            do {
                cal.add(Calendar.DAY_OF_YEAR, stepDays)
            } while (cal.timeInMillis <= now)
            return cal.timeInMillis
        }
    }
}
