package ru.mailmind.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import ru.mailmind.app.ai.AiPresets
import ru.mailmind.app.model.AiBackend
import ru.mailmind.app.model.AiConfig
import ru.mailmind.app.model.MailCategory

class SettingsStore(context: Context, private val secrets: SecretStore) {
    private val prefs = context.applicationContext
        .getSharedPreferences("mailmind_settings", Context.MODE_PRIVATE)
    private val _activeAccountId = MutableStateFlow(prefs.getLong(KEY_ACTIVE_ACCOUNT, 0L))
    val activeAccountId: StateFlow<Long> = _activeAccountId.asStateFlow()

    init {
        migrateLegacyAiKey()
    }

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
    fun gigaScope(): String = prefs.getString(KEY_AI_GIGA_SCOPE, DEFAULT_GIGA_SCOPE) ?: DEFAULT_GIGA_SCOPE

    fun autoProcess(): Boolean = prefs.getBoolean(KEY_AI_AUTO_PROCESS, true)
    fun setAutoProcess(value: Boolean) = prefs.edit().putBoolean(KEY_AI_AUTO_PROCESS, value).apply()
    fun autoSort(): Boolean = prefs.getBoolean(KEY_AI_AUTO_SORT, false)
    fun setAutoSort(value: Boolean) = prefs.edit().putBoolean(KEY_AI_AUTO_SORT, value).apply()

    fun saveLastAutoSort(accountId: Long, messageIds: Collection<Long>) {
        if (accountId <= 0 || messageIds.isEmpty()) return
        prefs.edit()
            .putLong(KEY_LAST_AUTO_SORT_ACCOUNT, accountId)
            .putStringSet(KEY_LAST_AUTO_SORT_IDS, messageIds.map { it.toString() }.toSet())
            .apply()
    }

    fun lastAutoSortAccountId(): Long? =
        prefs.getLong(KEY_LAST_AUTO_SORT_ACCOUNT, -1L).takeIf { it > 0 }

    fun lastAutoSortMessageIds(): Set<Long> =
        prefs.getStringSet(KEY_LAST_AUTO_SORT_IDS, emptySet())
            ?.mapNotNull { it.toLongOrNull() }
            ?.toSet()
            .orEmpty()

    fun clearLastAutoSort() {
        prefs.edit()
            .remove(KEY_LAST_AUTO_SORT_ACCOUNT)
            .remove(KEY_LAST_AUTO_SORT_IDS)
            .apply()
    }

    fun notificationsGrouped(): Boolean = prefs.getBoolean(KEY_NOTIFICATIONS_GROUPED, true)
    fun setNotificationsGrouped(value: Boolean) =
        prefs.edit().putBoolean(KEY_NOTIFICATIONS_GROUPED, value).apply()

    fun saveSentCopy(): Boolean = prefs.getBoolean(KEY_SAVE_SENT_COPY, true)
    fun setSaveSentCopy(value: Boolean) = prefs.edit().putBoolean(KEY_SAVE_SENT_COPY, value).apply()

    fun quietHoursEnabled(): Boolean = prefs.getBoolean(KEY_QUIET_HOURS_ENABLED, false)
    fun setQuietHoursEnabled(value: Boolean) =
        prefs.edit().putBoolean(KEY_QUIET_HOURS_ENABLED, value).apply()

    fun quietStartMinutes(): Int = prefs.getInt(KEY_QUIET_START_MINUTES, DEFAULT_QUIET_START)
    fun setQuietStartMinutes(minutes: Int) =
        prefs.edit().putInt(KEY_QUIET_START_MINUTES, minutes.coerceIn(0, 1439)).apply()

    fun quietEndMinutes(): Int = prefs.getInt(KEY_QUIET_END_MINUTES, DEFAULT_QUIET_END)
    fun setQuietEndMinutes(minutes: Int) =
        prefs.edit().putInt(KEY_QUIET_END_MINUTES, minutes.coerceIn(0, 1439)).apply()

    fun isNotificationsEnabledForAccount(accountId: Long): Boolean =
        accountId.toString() !in prefs.getStringSet(KEY_NOTIFICATION_MUTED_ACCOUNTS, emptySet()).orEmpty()

    fun setNotificationsEnabledForAccount(accountId: Long, enabled: Boolean) {
        val muted = prefs.getStringSet(KEY_NOTIFICATION_MUTED_ACCOUNTS, emptySet())
            .orEmpty()
            .toMutableSet()
        if (enabled) muted -= accountId.toString() else muted += accountId.toString()
        prefs.edit().putStringSet(KEY_NOTIFICATION_MUTED_ACCOUNTS, muted).apply()
    }

    fun backgroundSync(): Boolean = prefs.getBoolean(KEY_BACKGROUND_SYNC, true)
    fun setBackgroundSync(value: Boolean) = prefs.edit().putBoolean(KEY_BACKGROUND_SYNC, value).apply()
    fun folderSeparator(accountId: Long): String? = prefs.getString(folderSeparatorKey(accountId), null)
    fun setFolderSeparator(accountId: Long, separator: String) {
        if (separator.isNotEmpty()) {
            prefs.edit().putString(folderSeparatorKey(accountId), separator).apply()
        }
    }

    /** null — пользователь ещё не выбирал; автосортировка использует вложенный MailMind. */
    fun folderMapping(accountId: Long, category: MailCategory): String? =
        prefs.getString(folderMappingKey(accountId, category), null)

    fun setFolderMapping(accountId: Long, category: MailCategory, target: String) {
        prefs.edit().putString(folderMappingKey(accountId, category), target).apply()
    }

    fun pinnedFolders(accountId: Long): Set<String> =
        prefs.getStringSet(pinnedFoldersKey(accountId), emptySet())?.toSet().orEmpty()

    fun setPinnedFolder(accountId: Long, folderName: String, pinned: Boolean) {
        val updated = pinnedFolders(accountId).toMutableSet()
        if (pinned) updated += folderName else updated -= folderName
        prefs.edit().putStringSet(pinnedFoldersKey(accountId), updated).apply()
    }

    /** UID, ниже которого ещё не загружена история папки. */
    fun olderCursorUid(accountId: Long, folderName: String): Long? =
        prefs.getLong(olderCursorKey(accountId, folderName), -1L).takeIf { it > 0 }

    fun setOlderCursorUid(accountId: Long, folderName: String, uid: Long?) {
        val editor = prefs.edit()
        if (uid == null || uid <= 0) {
            editor.remove(olderCursorKey(accountId, folderName))
        } else {
            editor.putLong(olderCursorKey(accountId, folderName), uid)
        }
        editor.apply()
    }
    fun idleSyncEnabled(): Boolean = prefs.getBoolean(KEY_IDLE_SYNC, true)
    fun setIdleSyncEnabled(value: Boolean) = prefs.edit().putBoolean(KEY_IDLE_SYNC, value).apply()
    fun notificationsEnabled(): Boolean = prefs.getBoolean(KEY_NOTIFICATIONS, true)
    fun setNotificationsEnabled(value: Boolean) =
        prefs.edit().putBoolean(KEY_NOTIFICATIONS, value).apply()
    /** false — уведомлять о каждом новом письме, true — только о важных. */
    fun notifyOnlyImportant(): Boolean = prefs.getBoolean(KEY_NOTIFY_ONLY_IMPORTANT, false)
    fun setNotifyOnlyImportant(value: Boolean) =
        prefs.edit().putBoolean(KEY_NOTIFY_ONLY_IMPORTANT, value).apply()
    fun notificationPermissionAsked(): Boolean = prefs.getBoolean(KEY_NOTIFICATION_ASKED, false)
    fun setNotificationPermissionAsked(value: Boolean) =
        prefs.edit().putBoolean(KEY_NOTIFICATION_ASKED, value).apply()

    fun hasAiKey(): Boolean = hasAiKey(aiPresetId())
    fun hasAiKey(presetId: String): Boolean =
        !secrets.get(SecretKeys.aiApiKey(presetId)).isNullOrBlank()

    fun storedAiApiKey(presetId: String = aiPresetId()): String? =
        secrets.get(SecretKeys.aiApiKey(presetId))?.takeIf { it.isNotBlank() }

    fun clearAiKey(presetId: String) {
        secrets.remove(SecretKeys.aiApiKey(presetId))
    }

    fun isAiActive(): Boolean {
        val preset = AiPresets.byId(aiPresetId())
        return isAiEnabled() && (preset.backend == AiBackend.LOCAL || hasAiKey(preset.id))
    }

    fun saveAiSettings(
        presetId: String,
        baseUrl: String,
        model: String,
        apiKey: String?,
        enabled: Boolean,
        sendBodies: Boolean,
        instructions: String,
        gigaScope: String = DEFAULT_GIGA_SCOPE,
    ) {
        if (!apiKey.isNullOrBlank()) {
            secrets.put(SecretKeys.aiApiKey(presetId), apiKey.trim())
        }
        prefs.edit()
            .putString(KEY_AI_PRESET, presetId)
            .putString(KEY_AI_BASE_URL, baseUrl.trim())
            .putString(KEY_AI_MODEL, model.trim())
            .putBoolean(KEY_AI_ENABLED, enabled)
            .putBoolean(KEY_AI_SEND_BODIES, sendBodies)
            .putString(KEY_AI_INSTRUCTIONS, instructions.trim())
            .putString(KEY_AI_GIGA_SCOPE, gigaScope.trim())
            .apply()
    }

    /** Конфигурация для запросов или null, если ИИ выключен / нет ключа. */
    fun aiConfig(): AiConfig? {
        if (!isAiEnabled()) return null
        val preset = AiPresets.byId(aiPresetId())
        val key = secrets.get(SecretKeys.aiApiKey(preset.id)).orEmpty()
        if (preset.backend != AiBackend.LOCAL && key.isBlank()) return null
        return AiConfig(
            baseUrl = aiBaseUrl(),
            model = aiModel(),
            apiKey = key,
            sendBodies = sendBodies(),
            instructions = aiInstructions(),
            backend = preset.backend,
            gigaScope = gigaScope(),
        )
    }

    private fun migrateLegacyAiKey() {
        runCatching {
            val legacy = secrets.get(SecretKeys.LEGACY_AI_API_KEY)?.takeIf { it.isNotBlank() } ?: return
            val presetId = prefs.getString(KEY_AI_PRESET, "deepseek") ?: "deepseek"
            if (secrets.get(SecretKeys.aiApiKey(presetId)).isNullOrBlank()) {
                secrets.put(SecretKeys.aiApiKey(presetId), legacy)
            }
            secrets.remove(SecretKeys.LEGACY_AI_API_KEY)
        }
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://api.deepseek.com/v1"
        const val DEFAULT_MODEL = "deepseek-chat"
        const val DEFAULT_GIGA_SCOPE = "GIGACHAT_API_PERS"
        private const val KEY_ACTIVE_ACCOUNT = "active_account_id"
        private fun folderSeparatorKey(accountId: Long) = "folder_separator_$accountId"
        private fun folderMappingKey(accountId: Long, category: MailCategory) =
            "folder_mapping_${accountId}_${category.key}"
        private fun pinnedFoldersKey(accountId: Long) = "pinned_folders_$accountId"
        private fun olderCursorKey(accountId: Long, folderName: String) =
            "older_cursor_${accountId}_$folderName"
        private const val KEY_AI_ENABLED = "ai_enabled"
        private const val KEY_AI_PRESET = "ai_preset"
        private const val KEY_AI_BASE_URL = "ai_base_url"
        private const val KEY_AI_MODEL = "ai_model"
        private const val KEY_AI_SEND_BODIES = "ai_send_bodies"
        private const val KEY_AI_INSTRUCTIONS = "ai_instructions"
        private const val KEY_AI_GIGA_SCOPE = "ai_giga_scope"
        private const val KEY_AI_AUTO_PROCESS = "ai_auto_process"
        private const val KEY_AI_AUTO_SORT = "ai_auto_sort"
        private const val KEY_LAST_AUTO_SORT_ACCOUNT = "last_auto_sort_account"
        private const val KEY_LAST_AUTO_SORT_IDS = "last_auto_sort_message_ids"
        private const val KEY_BACKGROUND_SYNC = "background_sync"
        private const val KEY_IDLE_SYNC = "idle_sync_enabled"
        private const val KEY_NOTIFICATIONS = "notifications_enabled"
        private const val KEY_NOTIFY_ONLY_IMPORTANT = "notify_only_important"
        private const val KEY_NOTIFICATIONS_GROUPED = "notifications_grouped"
        private const val KEY_SAVE_SENT_COPY = "save_sent_copy"
        private const val KEY_QUIET_HOURS_ENABLED = "quiet_hours_enabled"
        private const val KEY_QUIET_START_MINUTES = "quiet_start_minutes"
        private const val KEY_QUIET_END_MINUTES = "quiet_end_minutes"
        private const val KEY_NOTIFICATION_MUTED_ACCOUNTS = "notification_muted_accounts"
        private const val KEY_NOTIFICATION_ASKED = "notification_permission_asked"
        const val DEFAULT_QUIET_START = 23 * 60
        const val DEFAULT_QUIET_END = 8 * 60
    }
}
