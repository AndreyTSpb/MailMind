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
import ru.mailmind.app.ai.AiPresets
import ru.mailmind.app.data.AccountEntity
import ru.mailmind.app.data.SettingsStore
import ru.mailmind.app.model.AiConfig

data class SettingsUiState(
    val presetId: String = "deepseek",
    val baseUrl: String = SettingsStore.DEFAULT_BASE_URL,
    val model: String = SettingsStore.DEFAULT_MODEL,
    val apiKeyInput: String = "",
    val aiEnabled: Boolean = false,
    val sendBodies: Boolean = true,
    val instructions: String = "",
    val hasAiKey: Boolean = false,
    val backgroundSync: Boolean = true,
    val notificationsEnabled: Boolean = true,
    val testing: Boolean = false,
    val saving: Boolean = false,
    val aiStatus: String? = null,
    val aiError: String? = null,
)

class SettingsViewModel(private val container: AppContainer) : ViewModel() {
    private val settings = container.settingsStore
    private val accountRepository = container.accountRepository

    val accounts: StateFlow<List<AccountEntity>> = accountRepository.observeAccounts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val activeAccountId: StateFlow<Long> = settings.activeAccountId

    private val _ui = MutableStateFlow(SettingsUiState())
    val ui: StateFlow<SettingsUiState> = _ui.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 2)
    val messages: SharedFlow<String> = _messages

    init {
        reload()
    }

    fun reload() {
        _ui.update {
            it.copy(
                presetId = settings.aiPresetId(),
                baseUrl = settings.aiBaseUrl(),
                model = settings.aiModel(),
                apiKeyInput = "",
                aiEnabled = settings.isAiEnabled(),
                sendBodies = settings.sendBodies(),
                instructions = settings.aiInstructions(),
                hasAiKey = settings.hasAiKey(),
                backgroundSync = settings.backgroundSync(),
                notificationsEnabled = settings.notificationsEnabled(),
                aiStatus = null,
                aiError = null,
            )
        }
    }

    fun selectPreset(id: String) {
        val preset = AiPresets.byId(id)
        _ui.update {
            it.copy(
                presetId = preset.id,
                baseUrl = preset.baseUrl,
                model = preset.model,
                aiError = null,
            )
        }
    }

    fun onBaseUrlChange(value: String) = _ui.update { it.copy(baseUrl = value, aiError = null) }
    fun onModelChange(value: String) = _ui.update { it.copy(model = value, aiError = null) }
    fun onApiKeyChange(value: String) = _ui.update { it.copy(apiKeyInput = value, aiError = null) }
    fun onAiEnabledChange(value: Boolean) = _ui.update { it.copy(aiEnabled = value, aiError = null) }
    fun onSendBodiesChange(value: Boolean) = _ui.update { it.copy(sendBodies = value) }
    fun onInstructionsChange(value: String) = _ui.update { it.copy(instructions = value) }

    fun saveAi() {
        val state = _ui.value
        val baseUrl = state.baseUrl.trim()
        val model = state.model.trim()
        val keyInput = state.apiKeyInput.trim()
        if (!baseUrl.startsWith("https://", ignoreCase = true)) {
            _ui.update { it.copy(aiError = "Адрес API должен начинаться с https://.") }
            return
        }
        if (model.isBlank()) {
            _ui.update { it.copy(aiError = "Укажите имя модели.") }
            return
        }
        if (state.aiEnabled && keyInput.isBlank() && !settings.hasAiKey()) {
            _ui.update { it.copy(aiError = "Укажите API-ключ или выключите использование ИИ.") }
            return
        }
        _ui.update { it.copy(saving = true, aiError = null, aiStatus = null) }
        try {
            settings.saveAiSettings(
                presetId = state.presetId,
                baseUrl = baseUrl,
                model = model,
                apiKey = keyInput.takeIf { it.isNotBlank() },
                enabled = state.aiEnabled,
                sendBodies = state.sendBodies,
                instructions = state.instructions,
            )
            _ui.update {
                it.copy(
                    saving = false,
                    apiKeyInput = "",
                    hasAiKey = settings.hasAiKey(),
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
        settings.clearAiKey()
        _ui.update {
            it.copy(
                apiKeyInput = "",
                hasAiKey = false,
                aiEnabled = false,
                aiStatus = "API-ключ удалён. Используется локальный фильтр.",
                aiError = null,
            )
        }
    }

    fun testAi() {
        val state = _ui.value
        val baseUrl = state.baseUrl.trim()
        val model = state.model.trim()
        val key = state.apiKeyInput.trim().ifBlank { settings.storedAiApiKey() }
        if (!baseUrl.startsWith("https://", ignoreCase = true)) {
            _ui.update { it.copy(aiError = "Адрес API должен начинаться с https://.") }
            return
        }
        if (model.isBlank()) {
            _ui.update { it.copy(aiError = "Укажите имя модели.") }
            return
        }
        if (key.isNullOrBlank()) {
            _ui.update { it.copy(aiError = "Сначала укажите API-ключ.") }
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

    fun setNotificationsEnabled(value: Boolean) {
        settings.setNotificationsEnabled(value)
        _ui.update { it.copy(notificationsEnabled = value) }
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
