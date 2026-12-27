package ru.mailmind.app.ui.mail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import ru.mailmind.app.AppContainer
import ru.mailmind.app.data.FolderEntity
import ru.mailmind.app.data.MessageEntity
import ru.mailmind.app.mail.MailException
import ru.mailmind.app.repository.DownloadedAttachment

sealed interface MessageEvent {
    data object Finished : MessageEvent
    data class Error(val message: String) : MessageEvent
}

@OptIn(ExperimentalCoroutinesApi::class)
class MessageViewModel(
    private val container: AppContainer,
    messageId: Long,
) : ViewModel() {
    private val mailRepository = container.mailRepository
    private val messageFlow = mailRepository.observeMessage(messageId)

    val message: StateFlow<MessageEntity?> = messageFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val ownEmail: StateFlow<String?> = messageFlow
        .map { it?.accountId }
        .distinctUntilChanged()
        .flatMapLatest { id ->
            if (id == null) flowOf(null) else container.accountRepository.observeAccounts().map { accounts ->
                accounts.firstOrNull { it.id == id }?.email
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val folders: StateFlow<List<FolderEntity>> = messageFlow
        .map { it?.accountId }
        .distinctUntilChanged()
        .flatMapLatest { accountId ->
            if (accountId == null) flowOf(emptyList()) else mailRepository.observeFolders(accountId)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val busy = MutableStateFlow(false)
    val htmlContent = MutableStateFlow<String?>(null)

    suspend fun downloadAttachment(index: Int): Result<DownloadedAttachment> {
        val current = message.value ?: return Result.failure(MailException("Письмо не загружено."))
        return mailRepository.downloadAttachment(current.accountId, current.id, index)
    }

    private val _events = MutableSharedFlow<MessageEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<MessageEvent> = _events

    init {
        viewModelScope.launch {
            try {
                val current = messageFlow.filterNotNull().first()
                val result = mailRepository.loadHtmlMessage(current.accountId, current.id)
                if (result.isSuccess) htmlContent.value = result.getOrNull()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // HTML необязателен: при ошибке остаётся текстовый режим.
            }
        }
        viewModelScope.launch {
            try {
                val current = messageFlow.filterNotNull().first()
                if (!current.isSeen) {
                    val result = mailRepository.markSeen(current.accountId, current.id)
                    if (result.isFailure) {
                        _events.tryEmit(
                            MessageEvent.Error(
                                result.exceptionOrNull()?.message
                                    ?: "Не удалось отметить письмо прочитанным.",
                            ),
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            }
        }
    }

    fun toggleFlag() {
        val current = message.value ?: return
        if (busy.value) return
        busy.value = true
        viewModelScope.launch {
            try {
                val result = mailRepository.toggleFlag(current.accountId, current.id)
                if (result.isFailure) {
                    _events.tryEmit(
                        MessageEvent.Error(
                            result.exceptionOrNull()?.message ?: "Не удалось изменить отметку.",
                        ),
                    )
                }
            } finally {
                busy.value = false
            }
        }
    }

    fun move(targetFolder: String) {
        val current = message.value ?: return
        if (busy.value) return
        busy.value = true
        viewModelScope.launch {
            try {
                val result = mailRepository.moveMessage(current.accountId, current.id, targetFolder)
                if (result.isSuccess) {
                    _events.tryEmit(MessageEvent.Finished)
                } else {
                    _events.tryEmit(
                        MessageEvent.Error(
                            result.exceptionOrNull()?.message ?: "Не удалось переместить письмо.",
                        ),
                    )
                }
            } finally {
                busy.value = false
            }
        }
    }

    fun delete() {
        val current = message.value ?: return
        if (busy.value) return
        busy.value = true
        viewModelScope.launch {
            try {
                val result = mailRepository.deleteMessage(current.accountId, current.id)
                if (result.isSuccess) {
                    _events.tryEmit(MessageEvent.Finished)
                } else {
                    _events.tryEmit(
                        MessageEvent.Error(
                            result.exceptionOrNull()?.message ?: "Не удалось удалить письмо.",
                        ),
                    )
                }
            } finally {
                busy.value = false
            }
        }
    }
}
