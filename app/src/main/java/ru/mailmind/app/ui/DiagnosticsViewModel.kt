package ru.mailmind.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ru.mailmind.app.AppContainer
import ru.mailmind.app.BuildConfig
import ru.mailmind.app.model.FolderRole
import ru.mailmind.app.model.MailCategory
import ru.mailmind.app.sync.PushSyncStatusHolder

data class AccountDiagnostics(
    val email: String,
    val provider: String,
    val lastSyncAt: Long?,
    val lastSyncError: String?,
    val folderCount: Int,
    val systemFolderCount: Int,
    val userFolderCount: Int,
    val systemRoles: List<String>,
    val separator: String?,
    val messageCount: Int,
    val unreadCount: Int,
    val configuredMappings: Int,
)

data class DiagnosticsData(
    val appVersion: String,
    val generatedAt: Long,
    val pushRunning: Boolean,
    val pushConnected: Int,
    val pushTotal: Int,
    val pushError: String?,
    val backgroundSync: Boolean,
    val idleSync: Boolean,
    val autoProcess: Boolean,
    val autoSort: Boolean,
    val notificationsEnabled: Boolean,
    val notificationsGrouped: Boolean,
    val quietHoursEnabled: Boolean,
    val quietStartMinutes: Int,
    val quietEndMinutes: Int,
    val lastAutoSortAccount: String?,
    val lastAutoSortCount: Int,
    val accounts: List<AccountDiagnostics>,
) {
    val totalFolders: Int get() = accounts.sumOf { it.folderCount }
    val totalMessages: Int get() = accounts.sumOf { it.messageCount }
}

data class DiagnosticsUiState(
    val loading: Boolean = false,
    val data: DiagnosticsData? = null,
    val error: String? = null,
)

class DiagnosticsViewModel(private val container: AppContainer) : ViewModel() {
    private val _state = MutableStateFlow(DiagnosticsUiState())
    val state: StateFlow<DiagnosticsUiState> = _state.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        if (_state.value.loading) return
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            try {
                _state.update {
                    it.copy(loading = false, data = loadDiagnostics(), error = null)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        loading = false,
                        error = e.message ?: "Не удалось собрать диагностические данные.",
                    )
                }
            }
        }
    }

    private suspend fun loadDiagnostics(): DiagnosticsData {
        val settings = container.settingsStore
        val accounts = container.accountRepository.accounts()
        val push = PushSyncStatusHolder.state.value
        val fdao = container.database.folderDao()
        val mdao = container.database.messageDao()
        val details = accounts.map { account ->
            val folders = fdao.getFolders(account.id)
            val roles = FolderRole.entries
                .filter { role -> role != FolderRole.CUSTOM && folders.any { it.roleEnum == role } }
                .map { it.title }
            val mapped = MailCategory.entries.count { category ->
                category != MailCategory.SPAM && settings.folderMapping(account.id, category) != null
            }
            AccountDiagnostics(
                email = account.email,
                provider = account.providerEnum.title,
                lastSyncAt = account.lastSyncAt,
                lastSyncError = account.lastSyncError,
                folderCount = folders.size,
                systemFolderCount = folders.count { it.roleEnum != FolderRole.CUSTOM },
                userFolderCount = folders.count { it.roleEnum == FolderRole.CUSTOM },
                systemRoles = roles,
                separator = settings.folderSeparator(account.id),
                messageCount = mdao.countForAccount(account.id),
                unreadCount = mdao.countUnreadForAccount(account.id),
                configuredMappings = mapped,
            )
        }
        val lastSortAccountId = settings.lastAutoSortAccountId()
        return DiagnosticsData(
            appVersion = BuildConfig.VERSION_NAME,
            generatedAt = System.currentTimeMillis(),
            pushRunning = push.running,
            pushConnected = push.connected,
            pushTotal = push.total,
            pushError = push.error,
            backgroundSync = settings.backgroundSync(),
            idleSync = settings.idleSyncEnabled(),
            autoProcess = settings.autoProcess(),
            autoSort = settings.autoSort(),
            notificationsEnabled = settings.notificationsEnabled(),
            notificationsGrouped = settings.notificationsGrouped(),
            quietHoursEnabled = settings.quietHoursEnabled(),
            quietStartMinutes = settings.quietStartMinutes(),
            quietEndMinutes = settings.quietEndMinutes(),
            lastAutoSortAccount = accounts.firstOrNull { it.id == lastSortAccountId }?.email,
            lastAutoSortCount = settings.lastAutoSortMessageIds().size,
            accounts = details,
        )
    }
}
