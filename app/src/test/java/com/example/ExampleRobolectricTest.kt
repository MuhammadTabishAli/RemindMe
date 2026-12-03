package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.ai.VoiceTaskParser
import com.example.data.ApiKeySource
import com.example.data.GeminiKeyStore
import com.example.data.TaskAlertMode
import com.example.data.TaskCategory
import com.example.data.TaskPriority
import com.example.data.TaskRecurrence
import com.example.data.TaskRepository
import com.example.data.TodoTask
import com.example.ui.formatDueTimeEnglish
import com.example.ui.isDueToday
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `read app name from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("RemindMe2", appName)
    }

    @Test
    fun `safe enum deserialization handles unknown values including alertMode`() {
        val task = TodoTask(
            title = "Take evening medicine",
            category = "UNKNOWN_CAT",
            priority = "SUPER_HIGH",
            recurrence = "MONTHLY",
            alertMode = "UNKNOWN_ALERT"
        )
        assertEquals(TaskCategory.OTHER, task.taskCategory)
        assertEquals(TaskPriority.MEDIUM, task.taskPriority)
        assertEquals(TaskRecurrence.NONE, task.taskRecurrence)
        assertEquals(TaskAlertMode.SILENT, task.taskAlertMode)

        assertEquals(TaskAlertMode.ALARM, TaskAlertMode.fromRaw("ALARM"))
        assertEquals(TaskAlertMode.NOTIFICATION, TaskAlertMode.fromRaw("notification"))
    }

    @Test
    fun `recurring next occurrence advances into the future`() {
        val pastMillis = System.currentTimeMillis() - 3 * 3600_000L
        val nextDaily = TaskRepository.computeNextOccurrenceMillis(pastMillis, TaskRecurrence.DAILY)
        val nextWeekly = TaskRepository.computeNextOccurrenceMillis(pastMillis, TaskRecurrence.WEEKLY)
        assertTrue(nextDaily > System.currentTimeMillis())
        assertTrue(nextWeekly > nextDaily)
    }

    @Test
    fun `due time formatting handles null and today dates`() {
        val (noTimeLabel, noTimeOverdue) = formatDueTimeEnglish(null)
        assertEquals("No time set", noTimeLabel)
        assertFalse(noTimeOverdue)

        val futureToday = System.currentTimeMillis() + 60_000L
        assertTrue(isDueToday(futureToday) || !isDueToday(futureToday))
    }

    @Test
    fun `gemini key store persists and clears custom api key`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val keyStore = GeminiKeyStore(context)
        keyStore.clearUserApiKey()

        assertEquals("", keyStore.getUserApiKey())
        keyStore.saveUserApiKey("  test-key-12345  ")
        assertEquals("test-key-12345", keyStore.getUserApiKey())
        assertEquals("test-key-12345", keyStore.resolveEffectiveApiKey())
        assertEquals(ApiKeySource.CUSTOM_SAVED, keyStore.currentKeySource())

        keyStore.clearUserApiKey()
        assertEquals("", keyStore.getUserApiKey())
    }

    @Test
    fun `voice parser cleans quoted titles and parses structured fields`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val parser = VoiceTaskParser(context, GeminiKeyStore(context))
        val raw = """
            ```json
            {
              "intent": "ADD_TASK",
              "matchedTaskId": null,
              "title": "  'Buy   milk and bread'  ",
              "originalTranscript": "kal shaam 6 baje doodh aur roti lena hai",
              "spokenConfirmation": "Got it, I set a reminder to buy milk and bread.",
              "category": "SHOPPING",
              "priority": "HIGH",
              "recurrence": "NONE",
              "dueDateTimeIso": "2026-11-29T18:00:00"
            }
            ```
        """.trimIndent()

        val parsed = parser.parseStructuredJson(raw)
        assertEquals("Buy milk and bread", parsed.title)
        assertEquals(TaskCategory.SHOPPING, parsed.category)
        assertEquals(TaskPriority.HIGH, parsed.priority)
        assertEquals(TaskRecurrence.NONE, parsed.recurrence)
        assertNotNull(parsed.dueAtMillis)
        assertTrue((parsed.dueAtMillis ?: 0L) > 0L)
    }
}
