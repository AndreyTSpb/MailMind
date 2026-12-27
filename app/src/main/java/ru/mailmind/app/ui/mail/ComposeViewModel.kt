package ru.mailmind.app.ui.mail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ru.mailmind.app.AppContainer
import ru.mailmind.app.ai.AiException
import ru.mailmind.app.data.AccountEntity
import ru.mailmind.app.model.Validation
import java.util.UUID

@OptIn(FlowPreview::class)
class ComposeViewModel(
    private val container: AppContainer,
    initialTo: String,
    initialCc: String = "",
    initialBcc: String = "",
    initialBody: String = "",
    initialSubject: String,
    inReplyTo: String?,
    initialDraftId: Long? = null,
) : ViewModel() {
    private val settings = container.settingsStore
    private val mailRepository = container.mailRepository
    private val accountOverride = MutableStateFlow<Long?>(null)

    val to = MutableStateFlow(initialTo)
    val cc = MutableStateFlow(initialCc)
    val bcc = MutableStateFlow(initialBcc)
    val subject = MutableStateFlow(initialSubject)
    val body = MutableStateFlow(initialBody)
    val sending = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)
    val sent = MutableStateFlow(false)
    val loadingDraft = MutableStateFlow(initialDraftId != null)
    val savingDraft = MutableStateFlow(false)
    val generatingReply = MutableStateFlow(false)
    val draftStatus = MutableStateFlow<String?>(null)
    val exitError = MutableStateFlow<String?>(null)
    val replying = MutableStateFlow(!inReplyTo.isNullOrBlank())

    val activeAccount: StateFlow<AccountEntity?> = combine(
        container.accountRepository.observeAccounts(),
        settings.activeAccountId,
        accountOverride,
    ) { accounts, activeId, overrideId ->
        val wanted = overrideId ?: activeId
        accounts.firstOrNull { it.id == wanted } ?: accounts.firstOrNull()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private var draftId: Long? = initialDraftId
    private var stableMessageId: String? = null
    private var originMessageId: String? = inReplyTo?.trim()?.takeIf { it.isNotEmpty() }
    private var editVersion = 0L
    private var savedVersion = 0L
    private val saveMutex = Mutex()
    private val changes = MutableSharedFlow<Unit>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    private val _close = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val close: SharedFlow<Unit> = _close

    init {
        if (initialDraftId != null) {
            viewModelScope.launch { loadDraft(initialDraftId) }
        }
        viewModelScope.launch {
            changes.debounce(AUTOSAVE_DELAY_MS).collect {
                persistDraft(manual = false, deleteEmpty = false)
            }
        }
    }

    fun updateTo(value: String) {
        if (to.value == value) return
        to.value = value
        markChanged()
    }

    fun updateSubject(value: String) {
        if (subject.value == value) return
        subject.value = value
        markChanged()
    }

    fun updateCc(value: String) {
        if (cc.value == value) return
        cc.value = value
        markChanged()
    }

    fun updateBcc(value: String) {
        if (bcc.value == value) return
        bcc.value = value
        markChanged()
    }

    fun updateBody(value: String) {
        if (body.value == value) return
        body.value = value
        markChanged()
    }

    private fun markChanged() {
        editVersion += 1
        error.value = null
        draftStatus.value = "Есть несохранённые изменения."
        changes.tryEmit(Unit)
    }

    private suspend fun loadDraft(id: Long) {
        val draft = mailRepository.getMessage(id)
        if (draft == null) {
            error.value = "Черновик не найден."
            loadingDraft.value = false
            return
        }
        draftId = draft.id
        stableMessageId = draft.messageId
        originMessageId = draft.threadKey.takeIf { it.isNotBlank() && it != draft.messageId }
        replying.value = originMessageId != null
        accountOverride.value = draft.accountId
        to.value = draft.to
        cc.value = draft.cc
        bcc.value = ""
        subject.value = draft.subject
        body.value = draft.bodyText
        editVersion = 0
        savedVersion = 0
        draftStatus.value = "Черновик загружен."
        loadingDraft.value = false
    }

    private fun hasContent(): Boolean =
        to.value.isNotBlank() || cc.value.isNotBlank() || bcc.value.isNotBlank() ||
            subject.value.isNotBlank() || body.value.isNotBlank()

    fun saveDraft() {
        viewModelScope.launch { persistDraft(manual = true, deleteEmpty = true) }
    }

    /**
     * Автосохранение вызывается после паузы в наборе. Ручное сохранение и выход
     * используют тот же метод, чтобы не открывать лишние IMAP-подключения.
     */
    private suspend fun persistDraft(manual: Boolean, deleteEmpty: Boolean): Boolean {
        return saveMutex.withLock {
            if (sending.value || loadingDraft.value) return@withLock false
            if (!hasContent()) {
                if (draftId != null && deleteEmpty) return@withLock deleteDraftLocked()
                if (manual) draftStatus.value = "Пустой черновик не сохраняется."
                return@withLock true
            }
            if (draftId != null && editVersion <= savedVersion) {
                if (manual) draftStatus.value = "Черновик уже сохранён."
                return@withLock true
            }
            val account = activeAccount.value
            val accountId = account?.id
            if (accountId == null) {
                error.value = "Нет активного почтового ящика."
                return@withLock false
            }
            val messageId = stableMessageId ?: newDraftMessageId(account)
            val versionAtStart = editVersion
            savingDraft.value = true
            error.value = null
            if (manual) draftStatus.value = "Сохраняем черновик…"
            val result = mailRepository.saveDraft(
                accountId = accountId,
                existingDraftId = draftId,
                messageId = messageId,
                to = to.value,
                cc = cc.value,
                subject = subject.value,
                body = body.value,
                inReplyTo = originMessageId,
            )
            savingDraft.value = false
            if (result.isSuccess) {
                val saved = result.getOrThrow()
                draftId = saved.id
                stableMessageId = messageId
                savedVersion = versionAtStart
                draftStatus.value = when {
                    editVersion > savedVersion -> "Есть несохранённые изменения."
                    manual -> "Черновик сохранён в папке «Черновики»."
                    else -> "Черновик сохранён автоматически."
                }
                true
            } else {
                error.value = result.exceptionOrNull()?.message ?: "Не удалось сохранить черновик."
                draftStatus.value = null
                false
            }
        }
    }

    private fun newDraftMessageId(account: AccountEntity): String {
        val domain = account.email.substringAfter('@', "mailmind.local").ifBlank { "mailmind.local" }
        return "<mailmind-draft-${UUID.randomUUID()}@$domain>"
    }

    private suspend fun deleteDraftLocked(): Boolean {
        val id = draftId ?: return true
        val accountId = activeAccount.value?.id ?: return false
        val result = mailRepository.deleteDraft(accountId, id)
        if (result.isSuccess) {
            draftId = null
            stableMessageId = null
            savedVersion = editVersion
            draftStatus.value = "Пустой черновик удалён."
            return true
        }
        error.value = result.exceptionOrNull()?.message ?: "Не удалось удалить пустой черновик."
        return false
    }

    fun exit() {
        if (sending.value) return
        viewModelScope.launch {
            if (loadingDraft.value) {
                _close.tryEmit(Unit)
                return@launch
            }
            if (persistDraft(manual = true, deleteEmpty = true)) {
                exitError.value = null
                _close.tryEmit(Unit)
            } else {
                exitError.value = error.value ?: "Не удалось сохранить черновик."
            }
        }
    }

    fun dismissExitError() {
        exitError.value = null
    }

    /** Закрыть экран без сохранения по явному подтверждению пользователя. */
    fun discardAndExit() {
        exitError.value = null
        _close.tryEmit(Unit)
    }

    fun send() {
        if (sending.value) return
        val recipients = to.value.trim()
        if (!Validation.areValidRecipients(recipients)) {
            error.value = "Проверьте адреса получателей."
            return
        }
        if (cc.value.isNotBlank() && !Validation.areValidRecipients(cc.value)) {
            error.value = "Проверьте адреса копии (Cc)."
            return
        }
        if (bcc.value.isNotBlank() && !Validation.areValidRecipients(bcc.value)) {
            error.value = "Проверьте адреса скрытой копии (Bcc)."
            return
        }
        sending.value = true
        error.value = null
        viewModelScope.launch {
            try {
                val accountId = activeAccount.value?.id
                if (accountId == null) {
                    error.value = "Нет активного почтового ящика."
                    return@launch
                }
                saveMutex.withLock {
                    val result = mailRepository.sendMessage(
                        accountId = accountId,
                        to = recipients,
                        cc = cc.value.trim(),
                        bcc = bcc.value.trim(),
                        subject = subject.value.trim(),
                        body = body.value,
                        inReplyTo = originMessageId,
                    )
                    if (result.isSuccess) {
                        draftId?.let { id ->
                            // Письмо уже отправлено. Если черновик удалить не удалось,
                            // не блокируем закрытие экрана: письмо всё равно ушло.
                            mailRepository.deleteDraft(accountId, id)
                        }
                        draftId = null
                        stableMessageId = null
                        savedVersion = editVersion
                        sent.value = true
                    } else {
                        error.value = result.exceptionOrNull()?.message ?: "Не удалось отправить письмо."
                    }
                }
            } finally {
                sending.value = false
            }
        }
    }

    fun generateAiReply() {
        if (generatingReply.value || sending.value) return
        val accountId = activeAccount.value?.id
        if (accountId == null) {
            error.value = "Нет активного почтового ящика."
            return
        }
        val config = settings.aiConfig()
        if (config == null) {
            error.value = "ИИ не включён или не настроен. Включите его в «Настройки → ИИ-агент»."
            return
        }
        val replyTo = originMessageId
        if (replyTo.isNullOrBlank()) {
            error.value = "ИИ-черновик доступен только для ответа на письмо."
            return
        }
        generatingReply.value = true
        error.value = null
        draftStatus.value = "ИИ готовит черновик ответа…"
        viewModelScope.launch {
            try {
                val original = mailRepository.findMessageByMessageId(accountId, replyTo)
                    ?: throw AiException(
                        "Исходное письмо не найдено в локальной базе. Откройте его и нажмите «Ответить» ещё раз.",
                    )
                val text = container.replyDraftGenerator.generate(config, original)
                body.value = text
                markChanged()
                draftStatus.value = "Черновик ИИ готов. Проверьте текст и отправьте вручную."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error.value = e.message ?: "Не удалось подготовить черновик ответа."
                draftStatus.value = null
            } finally {
                generatingReply.value = false
            }
        }
    }

    companion object {
        const val AUTOSAVE_DELAY_MS = 8_000L
    }
}
