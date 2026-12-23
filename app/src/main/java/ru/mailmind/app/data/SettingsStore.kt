package ru.mailmind.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import ru.mailmind.app.model.AiConfig

class SettingsStore(context: Context, private val secrets: SecretStore) {
    private val prefs = context.applicationContext
        .getSharedPreferences("mailmind_settings", Context.MODE_PRIVATE)
    private val _activeAccountId = MutableStateFlow(prefs.getLong(KEY_ACTIVE_ACCOUNT, 0L))
    val activeAccountId: StateFlow<Long> = _activeAccountId.asStateFlow()

    fun setActiveAccountId(id: Long) {
        prefs.edit().putLong(KEY_ACTIVE_ACCOUNT, id).apply()
        _activeAccountId.value = id
    }

    fun isAiEnabled(): Boolean = prefs.getBoolean(KEY_AI_ENABLED, false)
    fun setAiEnabled(value: Boolean) = prefs.edit().putBoolean(KEY_AI_ENABLED, value).apply()

    fun aiPresetId(): String = prefs.getString(KEY_AI_PRESET, "deepseek") ?: "deepseek"
    fun aiBaseUrl(): String = prefs.getString(KEY_AI_BASE_URL, DEFAULT_BASE_URL) ?: DEFAULT_BASE_URL
    fun aiModel(): String = prefs.getString(KEY_AI_MODEL, DEFAULT_MODEL) ?: DEFAULT_MODEL
    fun sendBodies(): Boolean = prefs.getBoolean(KEY_AI_SEND_BODIES, true)
    fun setSendBodies(value: Boolean) = prefs.edit().putBoolean(KEY_AI_SEND_BODIES, value).apply()
    fun aiInstructions(): String = prefs.getString(KEY_AI_INSTRUCTIONS, "") ?: ""
    fun setAiInstructions(value: String) = prefs.edit().putString(KEY_AI_INSTRUCTIONS, value).apply()

    fun autoProcess(): Boolean = prefs.getBoolean(KEY_AI_AUTO_PROCESS, true)
    fun setAutoProcess(value: Boolean) = prefs.edit().putBoolean(KEY_AI_AUTO_PROCESS, value).apply()
    fun autoSort(): Boolean = prefs.getBoolean(KEY_AI_AUTO_SORT, false)
    fun setAutoSort(value: Boolean) = prefs.edit().putBoolean(KEY_AI_AUTO_SORT, value).apply()

    fun backgroundSync(): Boolean = prefs.getBoolean(KEY_BACKGROUND_SYNC, true)
    fun setBackgroundSync(value: Boolean) = prefs.edit().putBoolean(KEY_BACKGROUND_SYNC, value).apply()
    fun notificationsEnabled(): Boolean = prefs.getBoolean(KEY_NOTIFICATIONS, true)
    fun setNotificationsEnabled(value: Boolean) =
        prefs.edit().putBoolean(KEY_NOTIFICATIONS, value).apply()
    fun notificationPermissionAsked(): Boolean = prefs.getBoolean(KEY_NOTIFICATION_ASKED, false)
    fun setNotificationPermissionAsked(value: Boolean) =
        prefs.edit().putBoolean(KEY_NOTIFICATION_ASKED, value).apply()

    fun hasAiKey(): Boolean = !secrets.get(SecretKeys.AI_API_KEY).isNullOrBlank()
    fun storedAiApiKey(): String? = secrets.get(SecretKeys.AI_API_KEY)?.takeIf { it.isNotBlank() }
    fun saveAiKey(apiKey: String) = secrets.put(SecretKeys.AI_API_KEY, apiKey.trim())
    fun clearAiKey() {
        secrets.remove(SecretKeys.AI_API_KEY)
        setAiEnabled(false)
    }

    fun isAiActive(): Boolean = isAiEnabled() && hasAiKey()

    fun saveAiSettings(
        presetId: String,
        baseUrl: String,
        model: String,
        apiKey: String?,
        enabled: Boolean,
        sendBodies: Boolean,
        instructions: String,
    ) {
        if (!apiKey.isNullOrBlank()) secrets.put(SecretKeys.AI_API_KEY, apiKey.trim())
        prefs.edit()
            .putString(KEY_AI_PRESET, presetId)
            .putString(KEY_AI_BASE_URL, baseUrl.trim())
            .putString(KEY_AI_MODEL, model.trim())
            .putBoolean(KEY_AI_ENABLED, enabled)
            .putBoolean(KEY_AI_SEND_BODIES, sendBodies)
            .putString(KEY_AI_INSTRUCTIONS, instructions.trim())
            .apply()
    }

    /** Конфигурация для запросов или null, если ИИ выключен / нет ключа. */
    fun aiConfig(): AiConfig? {
        if (!isAiActive()) return null
        val key = secrets.get(SecretKeys.AI_API_KEY)?.takeIf { it.isNotBlank() } ?: return null
        return AiConfig(
            baseUrl = aiBaseUrl(),
            model = aiModel(),
            apiKey = key,
            sendBodies = sendBodies(),
            instructions = aiInstructions(),
        )
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://api.deepseek.com/v1"
        const val DEFAULT_MODEL = "deepseek-chat"
        private const val KEY_ACTIVE_ACCOUNT = "active_account_id"
        private const val KEY_AI_ENABLED = "ai_enabled"
        private const val KEY_AI_PRESET = "ai_preset"
        private const val KEY_AI_BASE_URL = "ai_base_url"
        private const val KEY_AI_MODEL = "ai_model"
        private const val KEY_AI_SEND_BODIES = "ai_send_bodies"
        private const val KEY_AI_INSTRUCTIONS = "ai_instructions"
        private const val KEY_AI_AUTO_PROCESS = "ai_auto_process"
        private const val KEY_AI_AUTO_SORT = "ai_auto_sort"
        private const val KEY_BACKGROUND_SYNC = "background_sync"
        private const val KEY_NOTIFICATIONS = "notifications_enabled"
        private const val KEY_NOTIFICATION_ASKED = "notification_permission_asked"
    }
}
