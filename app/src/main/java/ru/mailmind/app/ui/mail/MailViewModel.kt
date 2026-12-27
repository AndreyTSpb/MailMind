package ru.mailmind.app.ui.mail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import ru.mailmind.app.AppContainer
import ru.mailmind.app.data.AccountEntity
import ru.mailmind.app.data.CategoryCount
import ru.mailmind.app.data.FolderEntity
import ru.mailmind.app.data.MessageEntity
import ru.mailmind.app.mail.MailErrors
import ru.mailmind.app.model.FolderRole
import ru.mailmind.app.model.MailCategory
import ru.mailmind.app.repository.MailRepository

data class UndoDeleteRequest(
    val messageId: Long,
    val originalFolder: String,
)

private data class AccountSelection(
    val accounts: List<AccountEntity>,
    val account: AccountEntity?,
)

private data class MessageQuery(
    val accountId: Long?,
    val folder: String,
    val category: MailCategory?,
    val query: String,
)

@OptIn(ExperimentalCoroutinesApi::class)
class MailViewModel(private val container: AppContainer) : ViewModel() {
    private val mailRepository = container.mailRepository
    private val accountRepository = container.accountRepository
    private val settings = container.settingsStore
    private val coordinator = container.syncCoordinator

    private val accountSelection = combine(
        accountRepository.observeAccounts(),
        settings.activeAccountId,
    ) { accounts, activeId ->
        AccountSelection(
            accounts = accounts,
            account = accounts.firstOrNull { it.id == activeId } ?: accounts.firstOrNull(),
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = AccountSelection(emptyList(), null),
    )

    val accounts: StateFlow<List<AccountEntity>> = accountSelection
        .map { it.accounts }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val activeAccount: StateFlow<AccountEntity?> = accountSelection
        .map { it.account }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val selectedFolder = MutableStateFlow(MailRepository.INBOX)
    val selectedCategory = MutableStateFlow<MailCategory?>(null)
    val searchQuery = MutableStateFlow("")
    val searchActive = MutableStateFlow(false)
    val syncing = MutableStateFlow(false)
    val clearingFolder = MutableStateFlow<String?>(null)
    val loadingOlder = MutableStateFlow(false)
    val searchingServer = MutableStateFlow(false)
    val selectionMode = MutableStateFlow(false)
    val selectedMessageIds = MutableStateFlow<Set<Long>>(emptySet())
    val batchBusy = MutableStateFlow(false)
    private val _olderExhausted = MutableStateFlow<Set<String>>(emptySet())
    val olderExhausted: StateFlow<Set<String>> = _olderExhausted
    private val _folderSeparator = MutableStateFlow<String?>(null)
    val folderSeparator: StateFlow<String?> = _folderSeparator
    private val _pinnedFolders = MutableStateFlow<Set<String>>(emptySet())
    val pinnedFolders: StateFlow<Set<String>> = _pinnedFolders

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 2)
    val events: SharedFlow<String> = _events
    private val _undoRequests = MutableSharedFlow<UndoDeleteRequest>(extraBufferCapacity = 4)
    val undoRequests: SharedFlow<UndoDeleteRequest> = _undoRequests
    private val deletingIds = mutableSetOf<Long>()

    init {
        viewModelScope.launch {
            accountSelection
                .map { it.account?.id }
                .distinctUntilChanged()
                .collect { id ->
                    _folderSeparator.value = id?.let { settings.folderSeparator(it) }
                    _pinnedFolders.value = id?.let { settings.pinnedFolders(it) }.orEmpty()
                }
        }
    }

    val folders: StateFlow<List<FolderEntity>> = activeAccount
        .map { it?.id }
        .distinctUntilChanged()
        .flatMapLatest { id ->
            if (id == null) flowOf(emptyList()) else mailRepository.observeFolders(id)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val query = combine(
        activeAccount.map { it?.id }.distinctUntilChanged(),
        selectedFolder,
        selectedCategory,
        searchQuery,
    ) { accountId, folder, category, search ->
        MessageQuery(
            accountId = accountId,
            folder = folder,
            category = category,
            query = search.trim(),
        )
    }.distinctUntilChanged()

    val messages: StateFlow<List<MessageEntity>> = query
        .flatMapLatest { q ->
            if (q.accountId == null) {
                flowOf(emptyList())
            } else {
                mailRepository.observeMessages(
                    accountId = q.accountId,
                    folder = q.folder,
                    category = q.category?.key,
                    query = q.query,
                )
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val categoryCounts: StateFlow<Map<MailCategory, Int>> = combine(
        activeAccount.map { it?.id }.distinctUntilChanged(),
        selectedFolder,
    ) { accountId, folder -> accountId to folder }
        .distinctUntilChanged()
        .flatMapLatest { (accountId, folder) ->
            if (accountId == null) {
                flowOf(emptyList<CategoryCount>())
            } else {
                mailRepository.observeCategoryCounts(accountId, folder)
            }
        }
        .map { counts ->
            counts.mapNotNull { item ->
                MailCategory.fromKey(item.category)?.let { category -> category to item.count }
            }.toMap()
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    val inboxPendingCount: StateFlow<Int> = activeAccount
        .map { it?.id }
        .distinctUntilChanged()
        .flatMapLatest { id ->
            if (id == null) {
                flowOf(0)
            } else {
                mailRepository.observeUnclassifiedCount(id, MailRepository.INBOX)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    init {
        viewModelScope.launch {
            accountRepository.observeAccounts().collect { accounts ->
                if (accounts.isNotEmpty() && accounts.none { it.id == settings.activeAccountId.value }) {
                    settings.setActiveAccountId(accounts.first().id)
                }
            }
        }
        viewModelScope.launch {
            accountSelection
                .map { it.account?.id }
                .distinctUntilChanged()
                .collect {
                    selectedFolder.value = MailRepository.INBOX
                    selectedCategory.value = null
                    searchQuery.value = ""
                    searchActive.value = false
                    val account = accountSelection.value.account
                    if (account != null && account.lastSyncAt == null) {
                        startSync(account.id, MailRepository.INBOX, includeFolders = true)
                    }
                }
        }
    }

    fun refresh() {
        val account = activeAccount.value ?: return
        val folder = selectedFolder.value
        _olderExhausted.value = _olderExhausted.value - olderKey(account.id, folder)
        startSync(
            accountId = account.id,
            folderName = folder,
            includeFolders = true,
            notifyNew = folder == MailRepository.INBOX,
        )
    }

    private fun olderKey(accountId: Long, folder: String): String = "$accountId:$folder"

    /** Догружает следующую страницу более старых писем выбранной папки. */
    fun loadOlder() {
        val account = activeAccount.value ?: return
        val folder = selectedFolder.value
        val key = olderKey(account.id, folder)
        if (loadingOlder.value || key in _olderExhausted.value) return
        loadingOlder.value = true
        viewModelScope.launch {
            try {
                val result = mailRepository.loadOlderMessages(account.id, folder)
                result.onSuccess { outcome ->
                    if (outcome.reachedStart || outcome.loaded == 0) {
                        _olderExhausted.value = _olderExhausted.value + key
                    }
                    if (outcome.loaded > 0) {
                        _events.tryEmit("Загружено старых писем: ${outcome.loaded}.")
                    } else {
                        _events.tryEmit("Более старых писем нет.")
                    }
                }.onFailure { error ->
                    _events.tryEmit(error.message ?: "Не удалось загрузить старые письма.")
                }
            } finally {
                loadingOlder.value = false
            }
        }
    }

    /** Ищет на сервере в выбранной папке и добавляет найденное в локальный список. */
    fun searchOnServer() {
        val account = activeAccount.value ?: return
        val folder = selectedFolder.value
        val query = searchQuery.value.trim()
        if (query.isEmpty()) {
            _events.tryEmit("Введите запрос для поиска.")
            return
        }
        if (searchingServer.value) return
        searchingServer.value = true
        viewModelScope.launch {
            try {
                val result = mailRepository.searchOnServer(account.id, folder, query)
                result.onSuccess { outcome ->
                    val message = when {
                        outcome.totalMatches == 0 -> "На сервере ничего не найдено."
                        outcome.totalMatches > MailRepository.SEARCH_PAGE_SIZE ->
                            "Найдено писем: ${outcome.totalMatches}. Загружены последние " +
                                "${MailRepository.SEARCH_PAGE_SIZE}."
                        else -> "Найдено писем: ${outcome.totalMatches}."
                    }
                    _events.tryEmit(message)
                }.onFailure { error ->
                    _events.tryEmit(error.message ?: "Не удалось выполнить поиск на сервере.")
                }
            } finally {
                searchingServer.value = false
            }
        }
    }

    fun togglePinnedFolder(folderName: String) {
        val accountId = activeAccount.value?.id ?: return
        val pinned = folderName !in _pinnedFolders.value
        settings.setPinnedFolder(accountId, folderName, pinned)
        _pinnedFolders.value = settings.pinnedFolders(accountId)
    }

    fun enterSelectionMode() {
        if (batchBusy.value || messages.value.isEmpty()) return
        selectedMessageIds.value = emptySet()
        selectionMode.value = true
    }

    fun exitSelectionMode() {
        if (batchBusy.value) return
        clearSelectionState()
    }

    private fun clearSelectionState() {
        selectionMode.value = false
        selectedMessageIds.value = emptySet()
    }

    fun toggleMessageSelection(messageId: Long) {
        if (!selectionMode.value || batchBusy.value) return
        val current = selectedMessageIds.value
        selectedMessageIds.value = if (messageId in current) current - messageId else current + messageId
    }

    fun toggleSelectAllVisibleMessages() {
        if (!selectionMode.value || batchBusy.value) return
        val visible = messages.value.map { it.id }.toSet()
        selectedMessageIds.value = if (visible.isNotEmpty() && selectedMessageIds.value.containsAll(visible)) {
            emptySet()
        } else {
            visible
        }
    }

    fun markSelectedSeen(seen: Boolean) {
        val accountId = activeAccount.value?.id ?: return
        val ids = selectedMessageIds.value.toList()
        if (ids.isEmpty() || batchBusy.value) return
        batchBusy.value = true
        viewModelScope.launch {
            try {
                mailRepository.setMessagesSeen(accountId, ids, seen)
                    .onSuccess { updated ->
                        _events.tryEmit(
                            if (seen) {
                                "Отмечено прочитанными: $updated."
                            } else {
                                "Отмечено непрочитанными: $updated."
                            },
                        )
                        clearSelectionState()
                    }
                    .onFailure { error ->
                        _events.tryEmit(error.message ?: "Не удалось изменить состояние писем.")
                    }
            } finally {
                batchBusy.value = false
            }
        }
    }

    fun moveSelectedToTrash() {
        val accountId = activeAccount.value?.id ?: return
        val ids = selectedMessageIds.value.toList()
        if (ids.isEmpty() || batchBusy.value) return
        val currentFolder = selectedFolder.value
        batchBusy.value = true
        viewModelScope.launch {
            try {
                val trash = container.database.folderDao().getByRole(accountId, FolderRole.TRASH.key)
                if (trash == null) {
                    _events.tryEmit("На сервере не найдена папка «Корзина». Удаление отменено.")
                    return@launch
                }
                if (trash.name == currentFolder) {
                    deleteSelectedPermanentlyInternal(accountId, ids)
                    return@launch
                }
                mailRepository.moveMessages(accountId, ids, trash.name)
                    .onSuccess { outcome ->
                        _events.tryEmit("Перемещено в «Корзину»: ${outcome.moved}.")
                        clearSelectionState()
                    }
                    .onFailure { error ->
                        _events.tryEmit(error.message ?: "Не удалось переместить письма в «Корзину».")
                    }
            } finally {
                batchBusy.value = false
            }
        }
    }

    fun moveSelectedMessages(targetFolder: String) {
        val accountId = activeAccount.value?.id ?: return
        val ids = selectedMessageIds.value.toList()
        if (ids.isEmpty() || batchBusy.value) return
        batchBusy.value = true
        viewModelScope.launch {
            try {
                mailRepository.moveMessages(accountId, ids, targetFolder)
                    .onSuccess { outcome ->
                        _events.tryEmit("Перемещено писем: ${outcome.moved}.")
                        clearSelectionState()
                    }
                    .onFailure { error ->
                        _events.tryEmit(error.message ?: "Не удалось переместить выбранные письма.")
                    }
            } finally {
                batchBusy.value = false
            }
        }
    }

    fun deleteSelectedPermanently() {
        val accountId = activeAccount.value?.id ?: return
        val ids = selectedMessageIds.value.toList()
        if (ids.isEmpty() || batchBusy.value) return
        batchBusy.value = true
        viewModelScope.launch {
            try {
                deleteSelectedPermanentlyInternal(accountId, ids)
            } finally {
                batchBusy.value = false
            }
        }
    }

    private suspend fun deleteSelectedPermanentlyInternal(accountId: Long, ids: List<Long>) {
        mailRepository.deleteMessagesPermanently(accountId, ids)
            .onSuccess { deleted ->
                _events.tryEmit("Удалено писем: $deleted.")
                clearSelectionState()
            }
            .onFailure { error ->
                _events.tryEmit(error.message ?: "Не удалось удалить выбранные письма.")
            }
    }

    /**
     * Удаляет письмо из списка. В обычной папке оно перемещается в «Корзину» с
     * возможностью вернуть; в «Корзине» — удаляется с сервера безвозвратно.
     */
    fun deleteFromList(messageId: Long): Deferred<Boolean>? {
        if (!deletingIds.add(messageId)) return null
        // Работа привязана к viewModelScope, поэтому продолжается, даже если
        // пользователь уже ушёл с экрана. UI ждёт результат, чтобы вернуть строку
        // на место только при ошибке.
        return viewModelScope.async {
            try {
                val message = mailRepository.getMessage(messageId)
                if (message == null) {
                    _events.tryEmit("Письмо не найдено.")
                    false
                } else {
                    val trashName = container.database.folderDao()
                        .getByRole(message.accountId, FolderRole.TRASH.key)
                        ?.name
                    val permanent = trashName != null && message.folder == trashName
                    val result = mailRepository.deleteMessage(message.accountId, messageId)
                    if (result.isSuccess) {
                        if (permanent) {
                            _events.tryEmit("Письмо удалено навсегда.")
                        } else {
                            _undoRequests.tryEmit(UndoDeleteRequest(messageId, message.folder))
                        }
                        true
                    } else {
                        _events.tryEmit(
                            result.exceptionOrNull()?.message ?: "Не удалось удалить письмо.",
                        )
                        false
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _events.tryEmit(MailErrors.userMessage(e))
                false
            } finally {
                deletingIds.remove(messageId)
            }
        }
    }

    /** Возвращает письмо из «Корзины» в исходную папку по действию «Вернуть». */
    fun undoDelete(messageId: Long, originalFolder: String) {
        if (!deletingIds.add(messageId)) return
        viewModelScope.launch {
            try {
                val message = mailRepository.getMessage(messageId)
                if (message == null) {
                    _events.tryEmit("Письмо уже удалено.")
                    return@launch
                }
                val result = mailRepository.moveMessage(message.accountId, messageId, originalFolder)
                if (result.isSuccess) {
                    _events.tryEmit("Письмо возвращено.")
                } else {
                    _events.tryEmit(
                        result.exceptionOrNull()?.message ?: "Не удалось вернуть письмо.",
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _events.tryEmit(MailErrors.userMessage(e))
            } finally {
                deletingIds.remove(messageId)
            }
        }
    }

    fun selectFolder(folderName: String) {
        if (selectedFolder.value == folderName) return
        if (!batchBusy.value) clearSelectionState()
        selectedFolder.value = folderName
        selectedCategory.value = null
        activeAccount.value?.let { startSync(it.id, folderName, includeFolders = false) }
    }

    /** Полностью очищает «Корзину» или «Спам» на сервере и локально. */
    fun emptyFolder(folderName: String) {
        if (clearingFolder.value != null) return
        val accountId = activeAccount.value?.id
        if (accountId == null) {
            _events.tryEmit("Нет активного почтового ящика.")
            return
        }
        clearingFolder.value = folderName
        viewModelScope.launch {
            try {
                val result = mailRepository.emptyFolder(accountId, folderName)
                if (result.isSuccess) {
                    val deleted = result.getOrThrow()
                    _events.tryEmit(
                        if (deleted > 0) {
                            "Папка очищена. Удалено писем: $deleted."
                        } else {
                            "В папке не было писем."
                        },
                    )
                } else {
                    _events.tryEmit(
                        result.exceptionOrNull()?.message ?: "Не удалось очистить папку.",
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _events.tryEmit(MailErrors.userMessage(e))
            } finally {
                clearingFolder.value = null
            }
        }
    }

    fun selectCategory(category: MailCategory?) {
        if (!batchBusy.value) clearSelectionState()
        selectedCategory.value = category
    }

    fun onSearchQueryChange(value: String) {
        if (!batchBusy.value) clearSelectionState()
        searchQuery.value = value
    }

    fun toggleSearch() {
        if (!batchBusy.value) clearSelectionState()
        searchActive.value = !searchActive.value
        if (!searchActive.value) searchQuery.value = ""
    }

    fun closeSearch() {
        if (!batchBusy.value) clearSelectionState()
        searchActive.value = false
        searchQuery.value = ""
    }

    fun onAccountSelected(accountId: Long) {
        if (settings.activeAccountId.value == accountId) return
        if (!batchBusy.value) clearSelectionState()
        settings.setActiveAccountId(accountId)
        selectedFolder.value = MailRepository.INBOX
        selectedCategory.value = null
        searchActive.value = false
        searchQuery.value = ""
        _olderExhausted.value = emptySet()
    }

    private fun startSync(
        accountId: Long,
        folderName: String,
        includeFolders: Boolean,
        notifyNew: Boolean = false,
    ) {
        if (syncing.value) return
        syncing.value = true
        viewModelScope.launch {
            try {
                val report = coordinator.syncAccount(
                    accountId = accountId,
                    folderName = folderName,
                    includeFolders = includeFolders,
                    processAgent = true,
                    notify = notifyNew,
                )
                if (report.agentError != null) {
                    _events.tryEmit("Почта синхронизирована. ИИ: ${report.agentError}")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _events.tryEmit(MailErrors.userMessage(e))
            } finally {
                syncing.value = false
                if (activeAccount.value?.id == accountId) {
                    _folderSeparator.value = settings.folderSeparator(accountId)
                }
            }
        }
    }
}
