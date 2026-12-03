package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.remindMeDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "remindme_preferences"
)

data class AppSettings(
    val defaultAlertMode: TaskAlertMode = TaskAlertMode.SILENT,
    val voiceConfirmationEnabled: Boolean = true,
    val morningSummaryEnabled: Boolean = true,
    val morningSummaryHour: Int = 8,
    val morningSummaryMinute: Int = 0
)

class PreferencesRepository(private val context: Context) {

    private object Keys {
        val DEFAULT_ALERT_MODE = stringPreferencesKey("default_alert_mode")
        val VOICE_CONFIRMATION = booleanPreferencesKey("voice_confirmation_enabled")
        val MORNING_SUMMARY = booleanPreferencesKey("morning_summary_enabled")
        val MORNING_HOUR = intPreferencesKey("morning_summary_hour")
        val MORNING_MINUTE = intPreferencesKey("morning_summary_minute")
    }

    val settingsFlow: Flow<AppSettings> = context.remindMeDataStore.data.map { prefs ->
        AppSettings(
            defaultAlertMode = TaskAlertMode.fromRaw(prefs[Keys.DEFAULT_ALERT_MODE]),
            voiceConfirmationEnabled = prefs[Keys.VOICE_CONFIRMATION] ?: true,
            morningSummaryEnabled = prefs[Keys.MORNING_SUMMARY] ?: true,
            morningSummaryHour = (prefs[Keys.MORNING_HOUR] ?: 8).coerceIn(0, 23),
            morningSummaryMinute = (prefs[Keys.MORNING_MINUTE] ?: 0).coerceIn(0, 59)
        )
    }

    suspend fun setDefaultAlertMode(mode: TaskAlertMode) {
        context.remindMeDataStore.edit { it[Keys.DEFAULT_ALERT_MODE] = mode.name }
    }

    suspend fun setVoiceConfirmationEnabled(enabled: Boolean) {
        context.remindMeDataStore.edit { it[Keys.VOICE_CONFIRMATION] = enabled }
    }

    suspend fun setMorningSummaryEnabled(enabled: Boolean) {
        context.remindMeDataStore.edit { it[Keys.MORNING_SUMMARY] = enabled }
    }

    suspend fun setMorningSummaryTime(hour: Int, minute: Int) {
        context.remindMeDataStore.edit { prefs ->
            prefs[Keys.MORNING_HOUR] = hour.coerceIn(0, 23)
            prefs[Keys.MORNING_MINUTE] = minute.coerceIn(0, 59)
        }
    }
}
