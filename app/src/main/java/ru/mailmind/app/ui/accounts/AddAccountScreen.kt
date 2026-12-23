@file:OptIn(ExperimentalMaterial3Api::class)

package ru.mailmind.app.ui.accounts

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import ru.mailmind.app.AppContainer
import ru.mailmind.app.mail.ProviderCatalog
import ru.mailmind.app.model.ConnectionSecurity
import ru.mailmind.app.model.MailProvider
import ru.mailmind.app.ui.ErrorBanner
import ru.mailmind.app.ui.viewModelFactory

@Composable
fun AddAccountScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onDone: () -> Unit,
) {
    val viewModel: AddAccountViewModel = viewModel(
        factory = viewModelFactory { AddAccountViewModel(container) },
    )
    val state by viewModel.state.collectAsStateWithLifecycle()
    var showPassword by rememberSaveable { mutableStateOf(false) }
    val uriHandler = LocalUriHandler.current

    LaunchedEffect(state.saved) {
        if (state.saved) onDone()
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text("Добавить почту") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Назад")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Выберите сервис",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MailProvider.entries.forEach { provider ->
                    FilterChip(
                        selected = state.provider == provider,
                        onClick = { viewModel.onProviderSelected(provider) },
                        label = {
                            Text(
                                when (provider) {
                                    MailProvider.MAIL_RU -> "Mail.ru"
                                    MailProvider.GMAIL -> "Gmail"
                                    MailProvider.YANDEX -> "Яндекс"
                                    MailProvider.OTHER -> "Другой"
                                },
                            )
                        },
                    )
                }
            }

            OutlinedTextField(
                value = state.email,
                onValueChange = viewModel::onEmailChange,
                label = { Text("Адрес почты") },
                placeholder = { Text("name@example.com") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = state.displayName,
                onValueChange = viewModel::onDisplayNameChange,
                label = { Text("Имя отправителя (необязательно)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = state.password,
                onValueChange = viewModel::onPasswordChange,
                label = { Text("Пароль для внешнего приложения") },
                supportingText = {
                    Text("Не основной пароль от почты. Хранится в зашифрованном виде.")
                },
                singleLine = true,
                visualTransformation = if (showPassword) {
                    VisualTransformation.None
                } else {
                    PasswordVisualTransformation()
                },
                trailingIcon = {
                    TextButton(onClick = { showPassword = !showPassword }) {
                        Text(if (showPassword) "Скрыть" else "Показать")
                    }
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
            )

            val hint = ProviderCatalog.hint(state.provider)
            val appPasswordUrl = hint.appPasswordUrl
            val helpUrl = hint.helpUrl
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                ),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = state.provider.title,
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = hint.instruction,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Column {
                        if (appPasswordUrl != null) {
                            TextButton(onClick = { uriHandler.openUri(appPasswordUrl) }) {
                                Text("Создать пароль приложения")
                            }
                        }
                        if (helpUrl.isNotBlank() && helpUrl != appPasswordUrl) {
                            TextButton(onClick = { uriHandler.openUri(helpUrl) }) {
                                Text("Инструкция провайдера")
                            }
                        }
                    }
                }
            }

            if (state.provider == MailProvider.OTHER || state.showAdvanced) {
                ServerFields(
                    title = "IMAP — входящая почта",
                    host = state.imapHost,
                    port = state.imapPort,
                    security = state.imapSecurity,
                    onHostChange = viewModel::onImapHostChange,
                    onPortChange = viewModel::onImapPortChange,
                    onSecurityChange = viewModel::onImapSecurityChange,
                )
                ServerFields(
                    title = "SMTP — исходящая почта",
                    host = state.smtpHost,
                    port = state.smtpPort,
                    security = state.smtpSecurity,
                    onHostChange = viewModel::onSmtpHostChange,
                    onPortChange = viewModel::onSmtpPortChange,
                    onSecurityChange = viewModel::onSmtpSecurityChange,
                )
            }
            if (state.provider != MailProvider.OTHER) {
                TextButton(onClick = viewModel::toggleAdvanced) {
                    Text(
                        if (state.showAdvanced) "Скрыть параметры серверов"
                        else "Показать параметры серверов",
                    )
                }
            }

            if (state.error != null) {
                ErrorBanner(text = state.error.orEmpty())
            }

            Button(
                onClick = viewModel::submit,
                enabled = !state.testing,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
            ) {
                if (state.testing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                    Text("  Проверяем IMAP и SMTP…")
                } else {
                    Text("Проверить и добавить")
                }
            }
            Text(
                text = "Проверяются вход по IMAP, отправка через SMTP и сертификат TLS. " +
                    "Письма не изменяются.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ServerFields(
    title: String,
    host: String,
    port: String,
    security: ConnectionSecurity,
    onHostChange: (String) -> Unit,
    onPortChange: (String) -> Unit,
    onSecurityChange: (ConnectionSecurity) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = host,
                onValueChange = onHostChange,
                label = { Text("Сервер") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = port,
                onValueChange = onPortChange,
                label = { Text("Порт") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.width(96.dp),
            )
        }
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ConnectionSecurity.entries.forEach { option ->
                FilterChip(
                    selected = security == option,
                    onClick = { onSecurityChange(option) },
                    label = { Text(option.title) },
                )
            }
        }
    }
}
