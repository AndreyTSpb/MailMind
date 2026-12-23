package ru.mailmind.app.ui.accounts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ru.mailmind.app.AppContainer
import ru.mailmind.app.mail.MailErrors
import ru.mailmind.app.mail.ProviderCatalog
import ru.mailmind.app.model.ConnectionSecurity
import ru.mailmind.app.model.MailProvider
import ru.mailmind.app.model.Validation
import ru.mailmind.app.repository.AccountException
import ru.mailmind.app.repository.NewAccountDraft

data class AddAccountUiState(
    val provider: MailProvider = MailProvider.OTHER,
    val providerTouched: Boolean = false,
    val email: String = "",
    val displayName: String = "",
    val password: String = "",
    val imapHost: String = "",
    val imapPort: String = "993",
    val imapSecurity: ConnectionSecurity = ConnectionSecurity.SSL_TLS,
    val smtpHost: String = "",
    val smtpPort: String = "465",
    val smtpSecurity: ConnectionSecurity = ConnectionSecurity.SSL_TLS,
    val showAdvanced: Boolean = false,
    val testing: Boolean = false,
    val error: String? = null,
    val saved: Boolean = false,
)

class AddAccountViewModel(private val container: AppContainer) : ViewModel() {
    private val _state = MutableStateFlow(AddAccountUiState())
    val state: StateFlow<AddAccountUiState> = _state.asStateFlow()

    fun onProviderSelected(provider: MailProvider) {
        _state.update { applyProvider(it, provider, touched = true) }
    }

    fun onEmailChange(value: String) {
        _state.update { current ->
            var next = current.copy(email = value, error = null)
            if (!current.providerTouched) {
                val detected = ProviderCatalog.detectProvider(value)
                if (detected != current.provider) {
                    next = if (detected == MailProvider.OTHER) {
                        current.copy(
                            email = value,
                            provider = MailProvider.OTHER,
                            imapHost = "",
                            imapPort = "993",
                            smtpHost = "",
                            smtpPort = "465",
                            imapSecurity = ConnectionSecurity.SSL_TLS,
                            smtpSecurity = ConnectionSecurity.SSL_TLS,
                            error = null,
                        )
                    } else {
                        applyProvider(current.copy(email = value, error = null), detected, touched = false)
                    }
                }
            }
            next
        }
    }

    fun onDisplayNameChange(value: String) = _state.update { it.copy(displayName = value, error = null) }
    fun onPasswordChange(value: String) = _state.update { it.copy(password = value, error = null) }
    fun onImapHostChange(value: String) = _state.update { it.copy(imapHost = value, error = null) }
    fun onImapPortChange(value: String) = _state.update { it.copy(imapPort = value.filter(Char::isDigit), error = null) }
    fun onImapSecurityChange(value: ConnectionSecurity) = _state.update { it.copy(imapSecurity = value, error = null) }
    fun onSmtpHostChange(value: String) = _state.update { it.copy(smtpHost = value, error = null) }
    fun onSmtpPortChange(value: String) = _state.update { it.copy(smtpPort = value.filter(Char::isDigit), error = null) }
    fun onSmtpSecurityChange(value: ConnectionSecurity) = _state.update { it.copy(smtpSecurity = value, error = null) }
    fun toggleAdvanced() = _state.update { it.copy(showAdvanced = !it.showAdvanced) }

    fun submit() {
        val current = _state.value
        if (current.testing) return
        val email = current.email.trim().lowercase()
        if (!Validation.isValidEmail(email)) {
            _state.update { it.copy(error = "Введите корректный адрес почты.") }
            return
        }
        var password = current.password.trim()
        if (current.provider == MailProvider.GMAIL) {
            // Google показывает пароль приложения группами по 4 символа.
            password = password.filterNot(Char::isWhitespace)
        }
        if (password.isBlank()) {
            _state.update { it.copy(error = "Введите пароль для внешнего приложения.") }
            return
        }
        val imapHost = current.imapHost.trim()
        val smtpHost = current.smtpHost.trim()
        if (imapHost.isBlank() || smtpHost.isBlank()) {
            _state.update { it.copy(error = "Укажите адреса IMAP- и SMTP-серверов.") }
            return
        }
        val imapPort = current.imapPort.toIntOrNull()
        val smtpPort = current.smtpPort.toIntOrNull()
        if (imapPort == null || imapPort !in 1..65535 || smtpPort == null || smtpPort !in 1..65535) {
            _state.update { it.copy(error = "Порты должны быть числами от 1 до 65535.") }
            return
        }
        val connection = ProviderCatalog.connectionFor(
            email = email,
            displayName = current.displayName,
            provider = current.provider,
            imapHost = imapHost,
            imapPort = imapPort,
            imapSecurity = current.imapSecurity,
            smtpHost = smtpHost,
            smtpPort = smtpPort,
            smtpSecurity = current.smtpSecurity,
        )
        _state.update { it.copy(testing = true, error = null) }
        viewModelScope.launch {
            try {
                container.mailService.testConnection(connection, password)
                val id = container.accountRepository.addAccount(NewAccountDraft(connection, password))
                container.settingsStore.setActiveAccountId(id)
                _state.update { it.copy(testing = false, saved = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: AccountException) {
                _state.update { it.copy(testing = false, error = e.message) }
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        testing = false,
                        error = MailErrors.userMessage(e).takeIf { msg -> msg.isNotBlank() }
                            ?: "Не удалось подключиться к почтовому ящику.",
                    )
                }
            }
        }
    }

    private fun applyProvider(
        state: AddAccountUiState,
        provider: MailProvider,
        touched: Boolean,
    ): AddAccountUiState {
        val preset = ProviderCatalog.preset(provider)
        return state.copy(
            provider = provider,
            providerTouched = touched,
            imapHost = preset?.imapHost.orEmpty(),
            imapPort = (preset?.imapPort ?: 993).toString(),
            imapSecurity = preset?.security ?: ConnectionSecurity.SSL_TLS,
            smtpHost = preset?.smtpHost.orEmpty(),
            smtpPort = (preset?.smtpPort ?: 465).toString(),
            smtpSecurity = preset?.security ?: ConnectionSecurity.SSL_TLS,
            error = null,
        )
    }
}
