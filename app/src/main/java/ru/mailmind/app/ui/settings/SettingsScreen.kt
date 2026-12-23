@file:OptIn(ExperimentalMaterial3Api::class)

package ru.mailmind.app.ui.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ru.mailmind.app.BuildConfig
import ru.mailmind.app.ai.AiPresets
import ru.mailmind.app.data.AccountEntity
import ru.mailmind.app.ui.ErrorBanner
import ru.mailmind.app.ui.LabeledSwitchRow
import ru.mailmind.app.ui.SectionHeader
import ru.mailmind.app.ui.formatLastSync

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onAddAccount: () -> Unit,
) {
    val accounts by viewModel.accounts.collectAsStateWithLifecycle()
    val activeAccountId by viewModel.activeAccountId.collectAsStateWithLifecycle()
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val snackbarHostState = remember { SnackbarHostState() }
    var showApiKey by remember { mutableStateOf(false) }
    var accountToDelete by remember { mutableStateOf<AccountEntity?>(null) }
    var notificationsGranted by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted -> notificationsGranted = granted }

    LaunchedEffect(Unit) {
        viewModel.messages.collect { snackbarHostState.showSnackbar(it) }
    }

    val preset = AiPresets.byId(ui.presetId)

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = { TopAppBar(title = { Text("Настройки") }) },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SectionHeader(text = "Почтовые ящики")
            accounts.forEach { account ->
                AccountCard(
                    account = account,
                    active = account.id == activeAccountId,
                    onSelect = { viewModel.selectAccount(account.id) },
                    onDelete = { accountToDelete = account },
                )
            }
            if (accounts.isEmpty()) {
                Text(
                    text = "Ящиков пока нет.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedButton(
                onClick = onAddAccount,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
            ) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Text("  Добавить ящик")
            }

            SectionHeader(text = "ИИ-агент")
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                ),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "Совместимый с OpenAI Chat Completions API. Без ключа используется " +
                            "локальный фильтр, письма никуда не отправляются.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AiPresets.all.forEach { item ->
                            FilterChip(
                                selected = ui.presetId == item.id,
                                onClick = { viewModel.selectPreset(item.id) },
                                label = { Text(item.title) },
                            )
                        }
                    }
                    OutlinedTextField(
                        value = ui.baseUrl,
                        onValueChange = viewModel::onBaseUrlChange,
                        label = { Text("Адрес API") },
                        supportingText = { Text("Например, https://api.deepseek.com/v1") },
                        singleLine = true,
                        enabled = !ui.testing && !ui.saving,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = ui.model,
                        onValueChange = viewModel::onModelChange,
                        label = { Text("Модель") },
                        singleLine = true,
                        enabled = !ui.testing && !ui.saving,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = ui.apiKeyInput,
                        onValueChange = viewModel::onApiKeyChange,
                        label = { Text("API-ключ") },
                        placeholder = {
                            if (ui.hasAiKey) Text("Ключ сохранён — оставьте пустым, чтобы не менять")
                        },
                        supportingText = {
                            Text("Ключ шифруется на устройстве и отправляется только выбранному сервису.")
                        },
                        singleLine = true,
                        enabled = !ui.testing && !ui.saving,
                        visualTransformation = if (showApiKey) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        trailingIcon = {
                            TextButton(onClick = { showApiKey = !showApiKey }) {
                                Text(if (showApiKey) "Скрыть" else "Показать")
                            }
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (ui.hasAiKey) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Filled.Check,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = " Ключ сохранён",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        } else {
                            Spacer(Modifier.size(1.dp))
                        }
                        TextButton(onClick = { uriHandler.openUri(preset.keyUrl) }) {
                            Text("Где взять ключ")
                        }
                    }
                    LabeledSwitchRow(
                        title = "Использовать ИИ для разбора",
                        subtitle = "Если выключено, работает локальный фильтр на устройстве.",
                        checked = ui.aiEnabled,
                        onCheckedChange = viewModel::onAiEnabledChange,
                        enabled = !ui.testing && !ui.saving,
                    )
                    LabeledSwitchRow(
                        title = "Передавать текст писем",
                        subtitle = "Отправлять ИИ также текст письма, а не только отправителя, тему и дату. " +
                            "Так классификация точнее.",
                        checked = ui.sendBodies,
                        onCheckedChange = viewModel::onSendBodiesChange,
                        enabled = !ui.testing && !ui.saving,
                    )
                    OutlinedTextField(
                        value = ui.instructions,
                        onValueChange = viewModel::onInstructionsChange,
                        label = { Text("Правила для ИИ (необязательно)") },
                        placeholder = { Text("Например: письма от бухгалтерии — в «Работу»; рассылки магазинов — в «Рассылки».") },
                        minLines = 3,
                        maxLines = 6,
                        enabled = !ui.testing && !ui.saving,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    ui.aiStatus?.let { status ->
                        Text(
                            text = status,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    ui.aiError?.let { error -> ErrorBanner(text = error) }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = viewModel::saveAi,
                            enabled = !ui.saving && !ui.testing,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            if (ui.saving) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                            } else {
                                Text("Сохранить")
                            }
                        }
                        OutlinedButton(
                            onClick = viewModel::testAi,
                            enabled = !ui.testing && !ui.saving,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            if (ui.testing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                )
                            } else {
                                Text("Проверить")
                            }
                        }
                    }
                    if (ui.hasAiKey) {
                        TextButton(
                            onClick = { viewModel.clearAiKey() },
                            enabled = !ui.testing && !ui.saving,
                        ) {
                            Text("Удалить сохранённый ключ", color = MaterialTheme.colorScheme.error)
                        }
                    }
                    Text(
                        text = "Проверка отправляет короткий тестовый запрос и может списать несколько токенов.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            SectionHeader(text = "Синхронизация и уведомления")
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
            ) {
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    LabeledSwitchRow(
                        title = "Фоновая синхронизация",
                        subtitle = "Проверять почту примерно каждые 15 минут и разбирать новые письма. " +
                            "Android может откладывать запуск для экономии батареи.",
                        checked = ui.backgroundSync,
                        onCheckedChange = viewModel::setBackgroundSync,
                    )
                    LabeledSwitchRow(
                        title = "Уведомлять о важных письмах",
                        subtitle = "Уведомление придёт, если ИИ оценил письмо не ниже 70 из 100.",
                        checked = ui.notificationsEnabled,
                        onCheckedChange = { enabled ->
                            viewModel.setNotificationsEnabled(enabled)
                            if (
                                enabled &&
                                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                !notificationsGranted
                            ) {
                                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        },
                    )
                    if (
                        ui.notificationsEnabled &&
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        !notificationsGranted
                    ) {
                        TextButton(
                            onClick = {
                                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            },
                        ) {
                            Text("Разрешить уведомления в Android")
                        }
                    }
                }
            }

            SectionHeader(text = "О приложении")
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                ),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "MailMind ${BuildConfig.VERSION_NAME}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Пароли приложений и API-ключи хранятся только на этом устройстве " +
                            "в зашифрованном виде. Почта синхронизируется напрямую с вашими " +
                            "почтовыми серверами по IMAP/SMTP. При включённом ИИ отправитель, тема, " +
                            "дата и (если включено) текст письма передаются выбранному ИИ-сервису.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "Приложение не отправляет письма автоматически и не удаляет их без " +
                            "вашего действия. Автосортировка переносит письма только в папки, " +
                            "созданные в вашем ящике.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    accountToDelete?.let { account ->
        AlertDialog(
            onDismissRequest = { accountToDelete = null },
            title = { Text("Удалить ящик?") },
            text = {
                Text(
                    "${account.email} будет удалён с устройства вместе с локальными письмами " +
                        "и сохранённым паролем. Письма на сервере не изменятся.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        accountToDelete = null
                        viewModel.deleteAccount(account.id)
                    },
                ) {
                    Text("Удалить", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { accountToDelete = null }) { Text("Отмена") }
            },
        )
    }
}

@Composable
private fun AccountCard(
    account: AccountEntity,
    active: Boolean,
    onSelect: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (active) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surface
            },
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = active, onClick = onSelect)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = account.email,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${account.providerEnum.title} · синхронизация: ${formatLastSync(account.lastSyncAt)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!account.lastSyncError.isNullOrBlank()) {
                    Text(
                        text = "Ошибка: ${account.lastSyncError}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            IconButton(onClick = onDelete) {
                Icon(
                    Icons.Filled.Delete,
                    contentDescription = "Удалить ящик ${account.email}",
                    tint = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}
