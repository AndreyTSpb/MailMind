package ru.mailmind.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ru.mailmind.app.AppContainer
import ru.mailmind.app.ai.AiEndpointPolicy
import ru.mailmind.app.ai.AiPresets
import ru.mailmind.app.data.AccountEntity
import ru.mailmind.app.data.FolderEntity
import ru.mailmind.app.data.SettingsStore
import ru.mailmind.app.model.AiBackend
import ru.mailmind.app.model.AiConfig
import ru.mailmind.app.model.FolderSortTargets
import ru.mailmind.app.model.MailCategory
import ru.mailmind.app.sync.PushSyncStatus
import ru.mailmind.app.sync.PushSyncStatusHolder

data class SettingsUiState(
    val presetId: String = "deepseek",
    val baseUrl: String = SettingsStore.DEFAULT_BASE_URL,
    val model: String = SettingsStore.DEFAULT_MODEL,
    val apiKeyInput: String = "",
    val aiEnabled: Boolean = false,
    val sendBodies: Boolean = true,
    val instructions: String = "",
    val gigaScope: String = SettingsStore.DEFAULT_GIGA_SCOPE,
    val hasAiKey: Boolean = false,
    val backgroundSync: Boolean = true,
    val saveSentCopy: Boolean = true,
    val idleSync: Boolean = true,
    val notificationsEnabled: Boolean = true,
    val notifyOnlyImportant: Boolean = false,
    val notificationsGrouped: Boolean = true,
    val quietHoursEnabled: Boolean = false,
    val quietStartMinutes: Int = SettingsStore.DEFAULT_QUIET_START,
    val quietEndMinutes: Int = SettingsStore.DEFAULT_QUIET_END,
    val accountNotifications: Map<Long, Boolean> = emptyMap(),
    val testing: Boolean = false,
    val saving: Boolean = false,
    val aiStatus: String? = null,
    val aiError: String? = null,
    val mappingAccountId: Long = 0,
    val mappingFolders: List<FolderEntity> = emptyList(),
    val folderMappings: Map<String, String> = emptyMap(),
    val folderSeparator: String? = null,
)

class SettingsViewModel(private val container: AppContainer) : ViewModel() {
    private val settings = container.settingsStore
    private val accountRepository = container.accountRepository

    val accounts: StateFlow<List<AccountEntity>> = accountRepository.observeAccounts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val activeAccountId: StateFlow<Long> = settings.activeAccountId
    val pushStatus: StateFlow<PushSyncStatus> = PushSyncStatusHolder.state

    private val _ui = MutableStateFlow(SettingsUiState())
    val ui: StateFlow<SettingsUiState> = _ui.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 2)
    val messages: SharedFlow<String> = _messages

    init {
        reload()
        viewModelScope.launch {
            settings.activeAccountId.collect { loadFolderMapping(it) }
        }
        viewModelScope.launch {
            accountRepository.observeAccounts().collect { accounts ->
                _ui.update { state ->
                    val updated = accounts.associate { account ->
                        account.id to (
                            state.accountNotifications[account.id]
                                ?: settings.isNotificationsEnabledForAccount(account.id)
                            )
                    }
                    state.copy(accountNotifications = updated)
                }
            }
        }
    }

    fun reload() {
        val presetId = settings.aiPresetId()
        _ui.update {
            it.copy(
                presetId = presetId,
                baseUrl = settings.aiBaseUrl(),
                model = settings.aiModel(),
                apiKeyInput = "",
                aiEnabled = settings.isAiEnabled(),
                sendBodies = settings.sendBodies(),
                instructions = settings.aiInstructions(),
                gigaScope = settings.gigaScope(),
                hasAiKey = settings.hasAiKey(presetId),
                backgroundSync = settings.backgroundSync(),
                saveSentCopy = settings.saveSentCopy(),
                idleSync = settings.idleSyncEnabled(),
                notificationsEnabled = settings.notificationsEnabled(),
                notifyOnlyImportant = settings.notifyOnlyImportant(),
                notificationsGrouped = settings.notificationsGrouped(),
                quietHoursEnabled = settings.quietHoursEnabled(),
                quietStartMinutes = settings.quietStartMinutes(),
                quietEndMinutes = settings.quietEndMinutes(),
                aiStatus = null,
                aiError = null,
            )
        }
        loadFolderMapping(settings.activeAccountId.value)
    }

    private fun loadFolderMapping(accountId: Long) {
        viewModelScope.launch {
            val folders = if (accountId == 0L) {
                emptyList()
            } else {
                container.database.folderDao().getFolders(accountId)
            }
            val mappings = sortableCategories().associate { category ->
                category.key to (settings.folderMapping(accountId, category) ?: FolderSortTargets.MAILMIND)
            }
            _ui.update {
                it.copy(
                    mappingAccountId = accountId,
                    mappingFolders = folders,
                    folderMappings = mappings,
                    folderSeparator = settings.folderSeparator(accountId),
                )
            }
        }
    }

    fun setFolderMapping(category: MailCategory, target: String) {
        val accountId = _ui.value.mappingAccountId
        if (accountId == 0L) return
        settings.setFolderMapping(accountId, category, target)
        _ui.update {
            it.copy(folderMappings = it.folderMappings + (category.key to target))
        }
    }

    /** Быстро вернуть все категории в группу MailMind под «Входящими». */
    fun useMailMindForAll() {
        val accountId = _ui.value.mappingAccountId
        if (accountId == 0L) return
        val categories = sortableCategories()
        categories.forEach { settings.setFolderMapping(accountId, it, FolderSortTargets.MAILMIND) }
        _ui.update {
            it.copy(folderMappings = categories.associate { category -> category.key to FolderSortTargets.MAILMIND })
        }
    }

    private fun sortableCategories(): List<MailCategory> =
        MailCategory.entries.filter { it != MailCategory.SPAM }

    fun selectPreset(id: String) {
        val preset = AiPresets.byId(id)
        _ui.update {
            it.copy(
                presetId = preset.id,
                baseUrl = preset.baseUrl,
                model = preset.model,
                apiKeyInput = "",
                hasAiKey = settings.hasAiKey(preset.id),
                aiError = null,
                aiStatus = null,
            )
        }
    }

    fun onBaseUrlChange(value: String) = _ui.update { it.copy(baseUrl = value, aiError = null) }
    fun onModelChange(value: String) = _ui.update { it.copy(model = value, aiError = null) }
    fun onApiKeyChange(value: String) = _ui.update { it.copy(apiKeyInput = value, aiError = null) }
    fun onAiEnabledChange(value: Boolean) = _ui.update { it.copy(aiEnabled = value, aiError = null) }
    fun onSendBodiesChange(value: Boolean) = _ui.update { it.copy(sendBodies = value) }
    fun onInstructionsChange(value: String) = _ui.update { it.copy(instructions = value) }
    fun onGigaScopeChange(value: String) = _ui.update { it.copy(gigaScope = value, aiError = null) }

    fun saveAi() {
        val state = _ui.value
        val preset = AiPresets.byId(state.presetId)
        val baseUrl = state.baseUrl.trim()
        val model = state.model.trim()
        val keyInput = state.apiKeyInput.trim()
        AiEndpointPolicy.validate(baseUrl, preset.backend)?.let { problem ->
            _ui.update { it.copy(aiError = problem) }
            return
        }
        if (model.isBlank()) {
            _ui.update { it.copy(aiError = "Укажите имя модели.") }
            return
        }
        if (state.aiEnabled && preset.keyRequired && keyInput.isBlank() && !settings.hasAiKey(preset.id)) {
            _ui.update {
                it.copy(aiError = "Не заполнен ключ доступа к ИИ. Укажите его или выключите использование ИИ.")
            }
            return
        }
        _ui.update { it.copy(saving = true, aiError = null, aiStatus = null) }
        try {
            settings.saveAiSettings(
                presetId = preset.id,
                baseUrl = baseUrl,
                model = model,
                apiKey = keyInput.takeIf { it.isNotBlank() },
                enabled = state.aiEnabled,
                sendBodies = state.sendBodies,
                instructions = state.instructions,
                gigaScope = state.gigaScope,
            )
            _ui.update {
                it.copy(
                    saving = false,
                    apiKeyInput = "",
                    hasAiKey = settings.hasAiKey(preset.id),
                    aiStatus = if (settings.isAiActive()) {
                        "Настройки сохранены. ИИ включён."
                    } else {
                        "Настройки сохранены. Сейчас работает локальный фильтр."
                    },
                    aiError = null,
                )
            }
        } catch (e: Exception) {
            _ui.update {
                it.copy(
                    saving = false,
                    aiError = "Не удалось сохранить настройки: ${e.message ?: "ошибка устройства"}",
                )
            }
        }
    }

    fun clearAiKey() {
        val state = _ui.value
        val preset = AiPresets.byId(state.presetId)
        settings.clearAiKey(preset.id)
        val stillHasKey = settings.hasAiKey(preset.id)
        val mustDisable = preset.backend != AiBackend.LOCAL && !stillHasKey
        if (mustDisable) settings.setAiEnabled(false)
        _ui.update {
            it.copy(
                apiKeyInput = "",
                hasAiKey = stillHasKey,
                aiEnabled = if (mustDisable) false else it.aiEnabled,
                aiStatus = if (mustDisable) {
                    "Ключ удалён. Используется локальный фильтр."
                } else {
                    "Ключ удалён."
                },
                aiError = null,
            )
        }
    }

    fun testAi() {
        val state = _ui.value
        val preset = AiPresets.byId(state.presetId)
        val baseUrl = state.baseUrl.trim()
        val model = state.model.trim()
        val key = state.apiKeyInput.trim().ifBlank { settings.storedAiApiKey(preset.id) }.orEmpty()
        AiEndpointPolicy.validate(baseUrl, preset.backend)?.let { problem ->
            _ui.update { it.copy(aiError = problem) }
            return
        }
        if (model.isBlank()) {
            _ui.update { it.copy(aiError = "Укажите имя модели.") }
            return
        }
        if (preset.keyRequired && key.isBlank()) {
            _ui.update { it.copy(aiError = "Сначала укажите ключ для выбранного ИИ-сервиса.") }
            return
        }
        _ui.update { it.copy(testing = true, aiError = null, aiStatus = null) }
        viewModelScope.launch {
            try {
                container.aiClient.testConnection(
                    AiConfig(
                        baseUrl = baseUrl,
                        model = model,
                        apiKey = key,
                        sendBodies = state.sendBodies,
                        instructions = state.instructions,
                        backend = preset.backend,
                        gigaScope = state.gigaScope,
                    ),
                )
                _ui.update {
                    it.copy(
                        testing = false,
                        aiStatus = "Соединение с ИИ-сервисом работает.",
                        aiError = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update {
                    it.copy(
                        testing = false,
                        aiError = e.message ?: "Не удалось подключиться к ИИ-сервису.",
                    )
                }
            }
        }
    }

    fun setBackgroundSync(value: Boolean) {
        settings.setBackgroundSync(value)
        container.applyBackgroundSyncSetting(value)
        _ui.update { it.copy(backgroundSync = value) }
    }

    fun setSaveSentCopy(value: Boolean) {
        settings.setSaveSentCopy(value)
        _ui.update { it.copy(saveSentCopy = value) }
    }

    fun setIdleSync(value: Boolean) {
        settings.setIdleSyncEnabled(value)
        container.applyIdleSyncSetting()
        // При выключенном push обычная проверка каждые 15 минут должна остаться
        // (если пользователь не выключил её отдельным переключателем).
        if (settings.backgroundSync()) {
            container.applyBackgroundSyncSetting(true)
        }
        _ui.update { it.copy(idleSync = value) }
    }

    fun setNotificationsEnabled(value: Boolean) {
        settings.setNotificationsEnabled(value)
        _ui.update { it.copy(notificationsEnabled = value) }
    }

    fun setNotifyOnlyImportant(value: Boolean) {
        settings.setNotifyOnlyImportant(value)
        _ui.update { it.copy(notifyOnlyImportant = value) }
    }

    fun setNotificationsGrouped(value: Boolean) {
        settings.setNotificationsGrouped(value)
        _ui.update { it.copy(notificationsGrouped = value) }
    }

    fun setQuietHoursEnabled(value: Boolean) {
        settings.setQuietHoursEnabled(value)
        _ui.update { it.copy(quietHoursEnabled = value) }
    }

    fun setQuietStartMinutes(minutes: Int) {
        settings.setQuietStartMinutes(minutes)
        _ui.update { it.copy(quietStartMinutes = settings.quietStartMinutes()) }
    }

    fun setQuietEndMinutes(minutes: Int) {
        settings.setQuietEndMinutes(minutes)
        _ui.update { it.copy(quietEndMinutes = settings.quietEndMinutes()) }
    }

    fun setAccountNotificationsEnabled(accountId: Long, enabled: Boolean) {
        settings.setNotificationsEnabledForAccount(accountId, enabled)
        _ui.update {
            it.copy(accountNotifications = it.accountNotifications + (accountId to enabled))
        }
    }

    fun testNotification() {
        viewModelScope.launch {
            _messages.tryEmit(container.notifier.testNotification())
        }
    }

    fun selectAccount(id: Long) {
        settings.setActiveAccountId(id)
    }

    fun deleteAccount(id: Long) {
        viewModelScope.launch {
            try {
                val remaining = accountRepository.accounts().filter { it.id != id }
                accountRepository.deleteAccount(id)
                if (settings.activeAccountId.value == id) {
                    settings.setActiveAccountId(remaining.firstOrNull()?.id ?: 0L)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _messages.tryEmit("Не удалось удалить ящик: ${e.message ?: "ошибка устройства"}")
            }
        }
    }
}
