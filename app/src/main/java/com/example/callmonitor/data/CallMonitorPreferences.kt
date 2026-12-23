package com.example.callmonitor.data

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

class CallMonitorPreferences(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val gson = Gson()

    fun getConfig(): ApiConfig {
        val positionName = prefs.getString(KEY_POPUP_POSITION, PopupPosition.TOP.name)
        val position = runCatching { PopupPosition.valueOf(positionName ?: PopupPosition.TOP.name) }
            .getOrDefault(PopupPosition.TOP)

        val savedToken = prefs.getString(KEY_AUTH_HEADER_VALUE, "").orEmpty()

        return ApiConfig(
            endpointUrl = ApiConfig.incomingCallEndpoint(),
            method = HttpMethod.POST,
            authHeaderName = ApiConfig.AUTH_HEADER_NAME,
            authHeaderValue = ApiConfig.formatAuthHeaderValue(savedToken),
            isScreeningEnabled = prefs.getBoolean(KEY_SCREENING_ENABLED, true),
            autoDismissOnCallEnd = prefs.getBoolean(KEY_AUTO_DISMISS, true),
            popupDurationSeconds = prefs.getInt(KEY_POPUP_DURATION, 60).coerceIn(10, 180),
            popupPosition = position
        )
    }

    fun saveConfig(config: ApiConfig) {
        prefs.edit()
            .putString(KEY_AUTH_HEADER_VALUE, ApiConfig.formatAuthHeaderValue(config.authHeaderValue))
            .putBoolean(KEY_SCREENING_ENABLED, config.isScreeningEnabled)
            .putBoolean(KEY_AUTO_DISMISS, config.autoDismissOnCallEnd)
            .putInt(KEY_POPUP_DURATION, config.popupDurationSeconds.coerceIn(10, 180))
            .putString(KEY_POPUP_POSITION, config.popupPosition.name)
            .apply()
    }

    fun getHistory(): List<CallHistoryEntry> {
        val raw = prefs.getString(KEY_HISTORY, null) ?: return emptyList()
        return runCatching {
            val type = object : TypeToken<List<CallHistoryEntry>>() {}.type
            gson.fromJson<List<CallHistoryEntry>>(raw, type) ?: emptyList()
        }.getOrDefault(emptyList())
    }

    fun addHistoryEntry(entry: CallHistoryEntry) {
        val updated = buildList {
            add(entry)
            addAll(getHistory())
        }.take(MAX_HISTORY_ENTRIES)

        prefs.edit()
            .putString(KEY_HISTORY, gson.toJson(updated))
            .apply()
    }

    fun clearHistory() {
        prefs.edit().remove(KEY_HISTORY).apply()
    }

    companion object {
        private const val PREFS_NAME = "call_monitor_prefs"
        private const val KEY_AUTH_HEADER_VALUE = "auth_header_value"
        private const val KEY_SCREENING_ENABLED = "screening_enabled"
        private const val KEY_AUTO_DISMISS = "auto_dismiss_on_call_end"
        private const val KEY_POPUP_DURATION = "popup_duration_seconds"
        private const val KEY_POPUP_POSITION = "popup_position"
        private const val KEY_HISTORY = "call_history"
        private const val MAX_HISTORY_ENTRIES = 20
    }
}
