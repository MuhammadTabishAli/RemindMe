package com.example.ai

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Base64
import android.util.Log
import com.example.data.GeminiKeyStore
import com.example.data.TaskCategory
import com.example.data.TaskPriority
import com.example.data.TaskRecurrence
import com.example.data.TodoTask
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

class ApiKeyRequiredException(message: String) : Exception(message)

class VoiceTaskParser(
    private val context: Context,
    private val keyStore: GeminiKeyStore
) {

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(45, TimeUnit.SECONDS)
            .build()
    }

    private val firebaseTaskSchema = Schema.obj(
        properties = mapOf(
            "intent" to Schema.enumeration(
                values = listOf("ADD_TASK", "COMPLETE_TASK"),
                description = "Use COMPLETE_TASK only if the user clearly says an existing task is finished or done. Otherwise use ADD_TASK."
            ),
            "matchedTaskId" to Schema.string(
                description = "Exact ID of the matching pending task if intent is COMPLETE_TASK, else null.",
                nullable = true
            ),
            "title" to Schema.string(
                description = "Clear, concise, readable task title in natural English (max 120 chars). Translate Urdu/Roman Urdu and polish broken English into a clean action title without extra filler words or timestamps."
            ),
            "originalTranscript" to Schema.string(
                description = "Faithful transcription of what the user said in Urdu, Roman Urdu, or English."
            ),
            "spokenConfirmation" to Schema.string(
                description = "Warm, natural 1-sentence English confirmation to speak aloud (e.g., 'Got it, I set a reminder to buy milk today at 6 PM.')."
            ),
            "category" to Schema.enumeration(
                values = listOf("HOME", "WORK", "SHOPPING", "HEALTH", "PRAYER_ROUTINE", "OTHER"),
                description = "Best matching category for the task."
            ),
            "priority" to Schema.enumeration(
                values = listOf("LOW", "MEDIUM", "HIGH", "URGENT"),
                description = "Priority inferred from tone and urgency cues in English or Urdu/Roman Urdu (e.g., urgent, asap, fauri, jaldi, zaroori, lazmi)."
            ),
            "recurrence" to Schema.enumeration(
                values = listOf("NONE", "DAILY", "WEEKLY"),
                description = "DAILY for every day/daily/rozana/har roz; WEEKLY for every week/weekly/har hafte/har jumma; else NONE."
            ),
            "dueDateTimeIso" to Schema.string(
                description = "Local date-time in exact format yyyy-MM-dd'T'HH:mm:ss if any date/time was mentioned or implied, or null if no time was mentioned.",
                nullable = true
            )
        ),
        optionalProperties = listOf("matchedTaskId", "dueDateTimeIso")
    )

    private val firebaseFallbackModel by lazy {
        Firebase.ai.generativeModel(
            modelName = GEMINI_MODEL,
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = firebaseTaskSchema
            }
        )
    }

    suspend fun parseAudioTask(
        audioBytes: ByteArray,
        activeTasks: List<TodoTask>
    ): Result<ParsedVoiceAction> {
        if (audioBytes.isEmpty()) {
            return Result.failure(IllegalArgumentException("No audio was captured. Please tap the mic and speak clearly."))
        }
        if (audioBytes.size > 18 * 1024 * 1024) {
            return Result.failure(IllegalArgumentException("Recording is too long. Please keep voice tasks under a few minutes."))
        }
        if (!isNetworkAvailable()) {
            return Result.failure(IOException("No internet connection. Please connect to Wi-Fi or mobile data and try again."))
        }

        val promptText = buildInstructionPrompt(activeTasks)
        val apiKey = keyStore.resolveEffectiveApiKey()

        return if (apiKey != null) {
            callGeminiRestApi(
                apiKey = apiKey,
                promptText = promptText,
                audioBytes = audioBytes
            )
        } else {
            callFirebaseAiFallback(
                promptText = promptText,
                audioBytes = audioBytes
            )
        }
    }

    suspend fun parseTextTask(
        userText: String,
        activeTasks: List<TodoTask>
    ): Result<ParsedVoiceAction> {
        val trimmed = userText.trim()
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("Please type a task or use the microphone."))
        }
        if (!isNetworkAvailable()) {
            return Result.failure(IOException("No internet connection. Please connect to Wi-Fi or mobile data and try again."))
        }

        val promptText = buildInstructionPrompt(activeTasks) + "\n\nUser typed text:\n\"$trimmed\""
        val apiKey = keyStore.resolveEffectiveApiKey()

        return if (apiKey != null) {
            callGeminiRestApi(
                apiKey = apiKey,
                promptText = promptText,
                audioBytes = null
            )
        } else {
            callFirebaseAiFallback(
                promptText = promptText,
                audioBytes = null
            )
        }
    }

    private suspend fun callGeminiRestApi(
        apiKey: String,
        promptText: String,
        audioBytes: ByteArray?
    ): Result<ParsedVoiceAction> = withContext(Dispatchers.IO) {
        try {
            val partsArray = JSONArray().apply {
                if (audioBytes != null) {
                    val encodedAudio = Base64.encodeToString(audioBytes, Base64.NO_WRAP)
                    put(
                        JSONObject().apply {
                            put(
                                "inlineData",
                                JSONObject().apply {
                                    put("mimeType", "audio/mp4")
                                    put("data", encodedAudio)
                                }
                            )
                        }
                    )
                }
                put(JSONObject().apply { put("text", promptText) })
            }

            val payload = JSONObject().apply {
                put(
                    "contents",
                    JSONArray().apply {
                        put(JSONObject().apply { put("parts", partsArray) })
                    }
                )
                put(
                    "generationConfig",
                    JSONObject().apply {
                        put("responseMimeType", "application/json")
                        put("responseSchema", buildRestJsonSchema())
                        put("temperature", 0.2)
                    }
                )
            }

            val request = Request.Builder()
                .url("https://generativelanguage.googleapis.com/v1beta/models/$GEMINI_MODEL:generateContent")
                .addHeader("x-goog-api-key", apiKey)
                .addHeader("Content-Type", "application/json")
                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            val response = withTimeout(60_000L) {
                httpClient.newCall(request).execute()
            }

            response.use { res ->
                val bodyString = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    val serverMsg = extractGeminiErrorMessage(bodyString)
                    Log.w(TAG, "Gemini REST error HTTP ${res.code}: $serverMsg")
                    val friendly = when (res.code) {
                        400, 401, 403 -> ApiKeyRequiredException(
                            "Invalid or unauthorized Gemini API key. Open Settings and paste a valid Gemini API key."
                        )
                        429 -> Exception("Gemini rate limit reached. Please wait a moment and try again.")
                        in 500..599 -> Exception("Gemini service is temporarily unavailable. Please try again shortly.")
                        else -> Exception(serverMsg.ifBlank { "Gemini request failed (HTTP ${res.code})." })
                    }
                    return@withContext Result.failure(friendly)
                }

                val root = JSONObject(bodyString)
                val candidates = root.optJSONArray("candidates")
                val firstCandidate = candidates?.optJSONObject(0)
                val contentObj = firstCandidate?.optJSONObject("content")
                val parts = contentObj?.optJSONArray("parts")
                val rawText = parts?.optJSONObject(0)?.optString("text").orEmpty()

                if (rawText.isBlank()) {
                    return@withContext Result.failure(
                        IllegalStateException("Gemini returned an empty response. Please try speaking again.")
                    )
                }
                Result.success(parseStructuredJson(rawText))
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Gemini REST call timed out", e)
            Result.failure(Exception("Request timed out after 60 seconds. Check your internet and try again.", e))
        } catch (e: SocketTimeoutException) {
            Log.e(TAG, "Gemini REST socket timeout", e)
            Result.failure(Exception("Connection timed out while contacting Gemini. Please try again.", e))
        } catch (e: UnknownHostException) {
            Log.e(TAG, "Gemini REST unreachable", e)
            Result.failure(Exception("No internet connection or Gemini server unreachable.", e))
        } catch (e: IOException) {
            Log.e(TAG, "Gemini REST IO error", e)
            Result.failure(Exception("Network error while contacting Gemini. Please check your connection.", e))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Gemini REST parsing failed", e)
            Result.failure(Exception(e.localizedMessage ?: "Failed to extract task details from Gemini.", e))
        }
    }

    private suspend fun callFirebaseAiFallback(
        promptText: String,
        audioBytes: ByteArray?
    ): Result<ParsedVoiceAction> {
        return try {
            val response = withTimeout(60_000L) {
                if (audioBytes != null) {
                    firebaseFallbackModel.generateContent(
                        content {
                            inlineData(audioBytes, "audio/mp4")
                            text(promptText)
                        }
                    )
                } else {
                    firebaseFallbackModel.generateContent(promptText)
                }
            }
            val rawJson = response.text
                ?: return Result.failure(IllegalStateException("Gemini returned an empty response. Please try again."))
            Result.success(parseStructuredJson(rawJson))
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Firebase AI parsing timed out", e)
            Result.failure(Exception("Request timed out. Check your internet connection and try again.", e))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Firebase AI fallback failed", e)
            val msg = e.localizedMessage.orEmpty()
            val needsKey = msg.contains("AppCheck", ignoreCase = true) ||
                msg.contains("403") ||
                msg.contains("API key", ignoreCase = true) ||
                msg.contains("attestation", ignoreCase = true) ||
                msg.contains("PERMISSION_DENIED", ignoreCase = true)
            if (needsKey) {
                Result.failure(
                    ApiKeyRequiredException(
                        "Gemini API key is missing. Open Settings (gear icon) and paste your Gemini API key."
                    )
                )
            } else {
                Result.failure(
                    Exception(msg.ifBlank { "Unable to process voice task. Check your connection or add a Gemini API key in Settings." }, e)
                )
            }
        }
    }

    private fun buildRestJsonSchema(): JSONObject {
        return JSONObject().apply {
            put("type", "OBJECT")
            put(
                "properties",
                JSONObject().apply {
                    put(
                        "intent",
                        JSONObject().apply {
                            put("type", "STRING")
                            put("enum", JSONArray(listOf("ADD_TASK", "COMPLETE_TASK")))
                        }
                    )
                    put(
                        "matchedTaskId",
                        JSONObject().apply {
                            put("type", "STRING")
                            put("nullable", true)
                        }
                    )
                    put("title", JSONObject().apply { put("type", "STRING") })
                    put("originalTranscript", JSONObject().apply { put("type", "STRING") })
                    put("spokenConfirmation", JSONObject().apply { put("type", "STRING") })
                    put(
                        "category",
                        JSONObject().apply {
                            put("type", "STRING")
                            put("enum", JSONArray(listOf("HOME", "WORK", "SHOPPING", "HEALTH", "PRAYER_ROUTINE", "OTHER")))
                        }
                    )
                    put(
                        "priority",
                        JSONObject().apply {
                            put("type", "STRING")
                            put("enum", JSONArray(listOf("LOW", "MEDIUM", "HIGH", "URGENT")))
                        }
                    )
                    put(
                        "recurrence",
                        JSONObject().apply {
                            put("type", "STRING")
                            put("enum", JSONArray(listOf("NONE", "DAILY", "WEEKLY")))
                        }
                    )
                    put(
                        "dueDateTimeIso",
                        JSONObject().apply {
                            put("type", "STRING")
                            put("nullable", true)
                        }
                    )
                }
            )
            put(
                "required",
                JSONArray(
                    listOf(
                        "intent",
                        "title",
                        "originalTranscript",
                        "spokenConfirmation",
                        "category",
                        "priority",
                        "recurrence"
                    )
                )
            )
        }
    }

    private fun extractGeminiErrorMessage(body: String): String {
        return try {
            JSONObject(body).optJSONObject("error")?.optString("message").orEmpty()
        } catch (_: Exception) {
            ""
        }
    }

    private fun isNetworkAvailable(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun buildInstructionPrompt(activeTasks: List<TodoTask>): String {
        val now = Date()
        val isoFormatter = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US)
        val dayFormatter = SimpleDateFormat("EEEE", Locale.US)
        val tz = TimeZone.getDefault().id
        val pendingSummary = if (activeTasks.isEmpty()) {
            "None"
        } else {
            activeTasks.take(25).joinToString("\n") { "- id=${it.id} | title=${it.title}" }
        }

        return """
            You are RemindMe2, a smart personal voice To-Do and reminder assistant.
            Current local date-time: ${isoFormatter.format(now)} (${dayFormatter.format(now)}), TimeZone: $tz.

            Language & Comprehension Rules:
            - Seamlessly understand spoken Urdu, Hindi-Urdu, mixed Urdu+English, Roman Urdu, and broken or rough English (e.g., "kal subah 9 baje doctor ke paas jana hai", "after 20 min chai banana", "today evening milk buy", "har roz fajar ke baad walk", "bijli ka bill pay karna zaroori", "dawai kha li ho gaya").
            - Output `title` as a clear, concise, well-written English action phrase (e.g., "Visit the doctor", "Make tea", "Buy milk", "Morning walk after Fajr", "Pay electricity bill"). Never leave the title in broken grammar or untranslated filler; remove redundant date/time words from the title when they belong in `dueDateTimeIso`.
            - Output `spokenConfirmation` as 1 warm, natural English sentence suitable for Text-to-Speech.
            - Keep `originalTranscript` as a faithful transcript of what the user actually spoke/typed.

            Time & Recurrence Rules:
            - Relative durations: "abhi", "foran", "now", "in 10 minutes", "10 minute baad", "after 20 min", "aadhe ghante baad", "half hour later", "2 ghante baad": add exact duration to current local date-time.
            - Time of day without explicit hour: "subah"/"morning" -> 09:00, "fajr" -> 05:30, "dopahar"/"noon"/"afternoon" -> 13:30, "asr" -> 16:30, "shaam"/"evening" -> 18:00, "maghrib" -> 17:45, "isha" -> 20:15, "raat"/"night" -> 21:00.
            - Explicit hours in Urdu or English: "subah 7 baje"/"7 morning" -> 07:00, "dopahar 2 baje" -> 14:00, "shaam 6 baje"/"6 evening" -> 18:00, "raat 11 baje"/"11 night" -> 23:00; handle "saade X" (X:30), "sawa X" (X:15), and "paune X" ((X-1):45).
            - Day words: "aaj"/"today" -> today (if the named time already passed earlier today and user did not mean right now, schedule tomorrow). "kal"/"tomorrow" -> +1 day. "parso"/"day after tomorrow" -> +2 days. Weekdays in English or Urdu (Peer/Monday, Mangal/Tuesday, Budh/Wednesday, Jumerat/Thursday, Jumma/Friday, Hafta/Saturday, Itwar/Sunday) -> next upcoming occurrence.
            - Recurrence: "har roz", "rozana", "roz", "har subah", "every day", "daily" -> DAILY. "har hafte", "har jumma", "weekly", "every week" -> WEEKLY. Otherwise NONE.
            - If the user does NOT mention or imply any date or time, set dueDateTimeIso to null.
            - Priority: URGENT for "urgent", "asap", "immediately", "emergency", "fauri", "foran", "abhi ke abhi"; HIGH for "important", "must", "zaroori", "lazmi", "jaldi", "bill", "doctor", "medicine", "dawai"; LOW for "later", "whenever", "aaram se", "no rush"; else MEDIUM.
            - Category: pick best match among HOME, WORK, SHOPPING, HEALTH, PRAYER_ROUTINE, OTHER.
            - Completion intent: if the user clearly says an existing pending task is done (e.g., "milk task done", "doodh wala kaam ho gaya", "dawai kha li"), set intent = COMPLETE_TASK and matchedTaskId to the best matching ID below. Otherwise use ADD_TASK.

            Active pending tasks:
            $pendingSummary
        """.trimIndent()
    }

    internal fun parseStructuredJson(rawJson: String): ParsedVoiceAction {
        val cleanedJson = rawJson.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val json = JSONObject(cleanedJson)
        val intent = VoiceIntent.fromRaw(json.optString("intent"))
        val matchedTaskId = json.optString("matchedTaskId").takeIf {
            it.isNotBlank() && !json.isNull("matchedTaskId") && it != "null"
        }
        val title = json.optString("title")
            .trim()
            .trim('"', '\'')
            .replace(Regex("\\s+"), " ")
            .ifBlank { "New Voice Reminder" }
            .take(160)
        val transcript = json.optString("originalTranscript").trim().take(600)
        val confirmation = json.optString("spokenConfirmation").trim()
            .ifBlank { "Got it, I saved \"$title\"." }
            .take(300)
        val category = TaskCategory.fromRaw(json.optString("category"))
        val priority = TaskPriority.fromRaw(json.optString("priority"))
        val recurrence = TaskRecurrence.fromRaw(json.optString("recurrence"))
        val dueIso = json.optString("dueDateTimeIso").takeIf {
            it.isNotBlank() && !json.isNull("dueDateTimeIso") && it != "null"
        }
        val dueMillis = dueIso?.let { parseLocalIsoToMillis(it) }

        return ParsedVoiceAction(
            intent = intent,
            matchedTaskId = matchedTaskId,
            title = title,
            originalTranscript = transcript,
            spokenConfirmation = confirmation,
            category = category,
            priority = priority,
            recurrence = recurrence,
            dueAtMillis = dueMillis
        )
    }

    private fun parseLocalIsoToMillis(iso: String): Long? {
        val cleaned = iso.trim().substringBefore("Z").substringBefore("+")
        val patterns = listOf("yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd'T'HH:mm", "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd")
        for (pattern in patterns) {
            try {
                val sdf = SimpleDateFormat(pattern, Locale.US).apply { isLenient = false }
                val parsed = sdf.parse(cleaned)
                if (parsed != null) {
                    if (pattern == "yyyy-MM-dd") {
                        val cal = Calendar.getInstance().apply {
                            time = parsed
                            set(Calendar.HOUR_OF_DAY, 9)
                            set(Calendar.MINUTE, 0)
                            set(Calendar.SECOND, 0)
                        }
                        return cal.timeInMillis
                    }
                    return parsed.time
                }
            } catch (_: Exception) {
            }
        }
        return null
    }

    private companion object {
        const val TAG = "VoiceTaskParser"
        const val GEMINI_MODEL = "gemini-2.5-flash"
    }
}
