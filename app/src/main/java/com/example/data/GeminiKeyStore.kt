package com.example.data

import android.content.Context
import android.content.SharedPreferences
import com.example.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ApiKeySource {
    CUSTOM_SAVED,
    BUILD_CONFIG,
    NONE
}

class GeminiKeyStore(context: Context) {

    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

    private val _userApiKey = MutableStateFlow(readSavedKey())
    val userApiKey: StateFlow<String> = _userApiKey.asStateFlow()

    private fun readSavedKey(): String {
        return prefs.getString(KEY_GEMINI_API, "").orEmpty().trim()
    }

    fun getUserApiKey(): String = _userApiKey.value

    fun saveUserApiKey(rawKey: String) {
        val cleaned = rawKey.trim()
        prefs.edit().putString(KEY_GEMINI_API, cleaned).apply()
        _userApiKey.value = cleaned
    }

    fun clearUserApiKey() {
        prefs.edit().remove(KEY_GEMINI_API).apply()
        _userApiKey.value = ""
    }

    fun resolveEffectiveApiKey(): String? {
        val saved = _userApiKey.value.trim()
        if (saved.isNotEmpty() && saved != PLACEHOLDER_KEY) {
            return saved
        }
        val buildKey = runCatching { BuildConfig.GEMINI_API_KEY.trim() }.getOrDefault("")
        if (buildKey.isNotEmpty() && buildKey != PLACEHOLDER_KEY) {
            return buildKey
        }
        return null
    }

    fun currentKeySource(): ApiKeySource {
        val saved = _userApiKey.value.trim()
        if (saved.isNotEmpty() && saved != PLACEHOLDER_KEY) {
            return ApiKeySource.CUSTOM_SAVED
        }
        val buildKey = runCatching { BuildConfig.GEMINI_API_KEY.trim() }.getOrDefault("")
        if (buildKey.isNotEmpty() && buildKey != PLACEHOLDER_KEY) {
            return ApiKeySource.BUILD_CONFIG
        }
        return ApiKeySource.NONE
    }

    private companion object {
        const val PREFS_NAME = "remindme_api_prefs"
        const val KEY_GEMINI_API = "gemini_api_key"
        const val PLACEHOLDER_KEY = "MY_GEMINI_API_KEY"
    }
}
