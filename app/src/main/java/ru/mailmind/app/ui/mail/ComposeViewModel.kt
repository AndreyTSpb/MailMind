package ru.mailmind.app.ui.mail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import ru.mailmind.app.AppContainer
import ru.mailmind.app.data.AccountEntity
import ru.mailmind.app.model.Validation

class ComposeViewModel(
    private val container: AppContainer,
    initialTo: String,
    initialSubject: String,
    private val inReplyTo: String?,
) : ViewModel() {
    private val settings = container.settingsStore
    private val mailRepository = container.mailRepository

    val to = MutableStateFlow(initialTo)
    val subject = MutableStateFlow(initialSubject)
    val body = MutableStateFlow("")
    val sending = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)
    val sent = MutableStateFlow(false)

    val activeAccount: StateFlow<AccountEntity?> = combine(
        container.accountRepository.observeAccounts(),
        settings.activeAccountId,
    ) { accounts, activeId ->
        accounts.firstOrNull { it.id == activeId } ?: accounts.firstOrNull()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val replying: Boolean = !inReplyTo.isNullOrBlank()

    fun send() {
        if (sending.value) return
        val recipients = to.value.trim()
        if (!Validation.areValidRecipients(recipients)) {
            error.value = "Проверьте адреса получателей."
            return
        }
        val accountId = activeAccount.value?.id
        if (accountId == null) {
            error.value = "Нет активного почтового ящика."
            return
        }
        sending.value = true
        error.value = null
        viewModelScope.launch {
            val result = mailRepository.sendMessage(
                accountId = accountId,
                to = recipients,
                subject = subject.value.trim(),
                body = body.value,
                inReplyTo = inReplyTo?.trim()?.takeIf { it.isNotEmpty() },
            )
            if (result.isSuccess) {
                sent.value = true
            } else {
                error.value = result.exceptionOrNull()?.message ?: "Не удалось отправить письмо."
            }
            sending.value = false
        }
    }
}
