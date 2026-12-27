@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package ru.mailmind.app.ui.settings

import android.Manifest
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.DisposableEffect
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
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import ru.mailmind.app.BuildConfig
import ru.mailmind.app.ai.AiPresets
import ru.mailmind.app.data.AccountEntity
import ru.mailmind.app.model.AiBackend
import ru.mailmind.app.ui.ErrorBanner
import ru.mailmind.app.ui.LabeledSwitchRow
import ru.mailmind.app.ui.SectionHeader
import ru.mailmind.app.ui.formatLastSync

private fun formatQuietTime(minutes: Int): String {
    val normalized = Math.floorMod(minutes, 24 * 60)
    return "%02d:%02d".format(normalized / 60, normalized % 60)
}

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onAddAccount: () -> Unit,
    onOpenDiagnostics: () -> Unit,
) {
    val accounts by viewModel.accounts.collectAsStateWithLifecycle()
    val activeAccountId by viewModel.activeAccountId.collectAsStateWithLifecycle()
    val activeAccount = accounts.firstOrNull { it.id == activeAccountId }
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val pushStatus by viewModel.pushStatus.collectAsStateWithLifecycle()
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
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                notificationsGranted =
                    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                    ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.POST_NOTIFICATIONS,
                    ) == PackageManager.PERMISSION_GRANTED
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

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
                        text = "OpenAI-совместимый API, GigaChat или локальный сервер (llama.cpp, Ollama, " +
                            "LM Studio). Без настроенного ИИ работает локальный фильтр, письма никуда " +
                            "не отправляются.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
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
                        supportingText = {
                            Text(
                                preset.hint.ifBlank {
                                    "Например, https://api.deepseek.com/v1"
                                },
                            )
                        },
                        singleLine = true,
                        enabled = !ui.testing && !ui.saving,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = ui.model,
                        onValueChange = viewModel::onModelChange,
                        label = { Text("Модель") },
                        supportingText = {
                            when {
                                preset.id == "gigachat-ai-studio" -> Text(
                                    "Например: GigaChat-4-708B-A41B или GigaChat-4-37B-A4B. " +
                                        "Точный список доступных моделей — в ответе GET /v1/models.",
                                )
                                preset.backend == AiBackend.GIGACHAT ->
                                    Text("Например: GigaChat, GigaChat-Pro, GigaChat-Max.")
                                preset.backend == AiBackend.LOCAL ->
                                    Text("Имя модели на сервере; для llama.cpp подойдёт имя из --alias.")
                                else -> Text("Имя модели из выбранного сервиса.")
                            }
                        },
                        singleLine = true,
                        enabled = !ui.testing && !ui.saving,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (preset.backend == AiBackend.GIGACHAT) {
                        Text(
                            text = "Scope GigaChat",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf(
                                "GIGACHAT_API_PERS" to "Физлица",
                                "GIGACHAT_API_B2B" to "Бизнес-пакет",
                                "GIGACHAT_API_CORP" to "Бизнес pay-as-you-go",
                            ).forEach { (scope, title) ->
                                FilterChip(
                                    selected = ui.gigaScope == scope,
                                    onClick = { viewModel.onGigaScopeChange(scope) },
                                    label = { Text(title) },
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = ui.apiKeyInput,
                        onValueChange = viewModel::onApiKeyChange,
                        label = { Text(preset.keyLabel) },
                        placeholder = {
                            when {
                                ui.hasAiKey -> Text("Ключ сохранён — оставьте пустым, чтобы не менять")
                                !preset.keyRequired -> Text("Обычно не требуется")
                                else -> Text("Вставьте ключ")
                            }
                        },
                        supportingText = {
                            if (preset.backend == AiBackend.LOCAL) {
                                Text("Необязателен. Нужен, только если сервер запущен с проверкой API-ключа.")
                            } else {
                                Text("Ключ шифруется на устройстве и отправляется только выбранному сервису.")
                            }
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
                    if (ui.hasAiKey || preset.keyUrl.isNotBlank()) {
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
                                Spacer(Modifier.weight(1f))
                            }
                            if (preset.keyUrl.isNotBlank()) {
                                TextButton(onClick = { uriHandler.openUri(preset.keyUrl) }) {
                                    Text("Где взять ключ")
                                }
                            }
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

            FolderMappingSection(
                account = activeAccount,
                ui = ui,
                onSelect = viewModel::setFolderMapping,
                onUseMailMindForAll = viewModel::useMailMindForAll,
            )

            SectionHeader(text = "Синхронизация и уведомления")
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
            ) {
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    LabeledSwitchRow(
                        title = "Push-синхронизация (IMAP IDLE)",
                        subtitle = "Получать новые письма сразу, пока работает служба. " +
                            "В строке состояния появится постоянное уведомление. Если выключить, " +
                            "почта проверяется как раньше — примерно каждые 15 минут.",
                        checked = ui.idleSync,
                        onCheckedChange = { enabled ->
                            viewModel.setIdleSync(enabled)
                            if (
                                enabled &&
                                ui.notificationsEnabled &&
                                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                !notificationsGranted
                            ) {
                                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        },
                    )
                    LabeledSwitchRow(
                        title = "Фоновая синхронизация",
                        subtitle = "Проверять почту примерно каждые 15 минут. Работает и как страховка, " +
                            "когда включён push. Android может откладывать запуск для экономии батареи.",
                        checked = ui.backgroundSync,
                        onCheckedChange = viewModel::setBackgroundSync,
                    )
                    LabeledSwitchRow(
                        title = "Сохранять копию в «Отправленные»",
                        subtitle = "После отправки сохранять копию письма на сервере. Для Gmail " +
                            "копия не добавляется — Gmail сохраняет её сам; существующий дубль " +
                            "по Message-ID не создаётся.",
                        checked = ui.saveSentCopy,
                        onCheckedChange = viewModel::setSaveSentCopy,
                    )
                    if (ui.idleSync) {
                        val pushStatusText = when {
                            !pushStatus.running -> "Служба Push сейчас не запущена."
                            pushStatus.total == 0 -> "Push запускается…"
                            pushStatus.error != null -> "Push: ${pushStatus.error}"
                            pushStatus.connected >= pushStatus.total ->
                                "Push подключён: ${pushStatus.connected} из ${pushStatus.total} ящиков."
                            else -> "Push подключается: ${pushStatus.connected} из ${pushStatus.total} ящиков."
                        }
                        Text(
                            text = "Push держит постоянное соединение и расходует батарею активнее. " +
                                "Если Android останавливает службу при экономии энергии, разрешите " +
                                "приложению работу в фоне в системных настройках. Фоновая проверка " +
                                "остаётся страховкой.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 6.dp),
                        )
                        Text(
                            text = pushStatusText,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (pushStatus.error != null) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                            modifier = Modifier.padding(bottom = 6.dp),
                        )
                        if (!ui.notificationsEnabled) {
                            Text(
                                text = "Push включён, но уведомления о новых письмах выключены — " +
                                    "включите переключатель ниже.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(bottom = 6.dp),
                            )
                        }
                    }
                    LabeledSwitchRow(
                        title = "Уведомлять о новых письмах",
                        subtitle = "Показывать уведомление при появлении нового письма. " +
                            "Push присылает его сразу, фоновая проверка — при ближайшем запуске.",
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
                    if (ui.notificationsEnabled) {
                        LabeledSwitchRow(
                            title = "Только важные письма",
                            subtitle = "Уведомлять только о письмах, которые ИИ оценил не ниже 70 из 100. " +
                                "Без настроенного ИИ этот режим уведомления не покажет.",
                            checked = ui.notifyOnlyImportant,
                            onCheckedChange = viewModel::setNotifyOnlyImportant,
                        )
                        LabeledSwitchRow(
                            title = "Группировать уведомления",
                            subtitle = "Одно сводное уведомление на несколько новых писем. " +
                                "Если выключить, каждое письмо придёт отдельным уведомлением.",
                            checked = ui.notificationsGrouped,
                            onCheckedChange = viewModel::setNotificationsGrouped,
                        )
                        LabeledSwitchRow(
                            title = "Тихие часы",
                            subtitle = "Не показывать уведомления в выбранный интервал. " +
                                "Письма при этом продолжат приходить в ящик.",
                            checked = ui.quietHoursEnabled,
                            onCheckedChange = viewModel::setQuietHoursEnabled,
                        )
                        if (ui.quietHoursEnabled) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        TimePickerDialog(
                                            context,
                                            { _, hour, minute ->
                                                viewModel.setQuietStartMinutes(hour * 60 + minute)
                                            },
                                            ui.quietStartMinutes / 60,
                                            ui.quietStartMinutes % 60,
                                            true,
                                        ).show()
                                    },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text("С ${formatQuietTime(ui.quietStartMinutes)}")
                                }
                                OutlinedButton(
                                    onClick = {
                                        TimePickerDialog(
                                            context,
                                            { _, hour, minute ->
                                                viewModel.setQuietEndMinutes(hour * 60 + minute)
                                            },
                                            ui.quietEndMinutes / 60,
                                            ui.quietEndMinutes % 60,
                                            true,
                                        ).show()
                                    },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text("До ${formatQuietTime(ui.quietEndMinutes)}")
                                }
                            }
                            Text(
                                text = "Тихие часы действуют по местному времени; интервал может " +
                                    "переходить через полночь.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(bottom = 4.dp),
                            )
                        }
                        if (accounts.isNotEmpty()) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            Text(
                                text = "Уведомления по ящикам",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 6.dp, bottom = 2.dp),
                            )
                            accounts.forEach { account ->
                                val accountEnabled = ui.accountNotifications[account.id] ?: true
                                LabeledSwitchRow(
                                    title = account.email,
                                    subtitle = if (accountEnabled) {
                                        "Уведомления для ящика включены."
                                    } else {
                                        "Уведомления для ящика выключены."
                                    },
                                    checked = accountEnabled,
                                    onCheckedChange = { enabled ->
                                        viewModel.setAccountNotificationsEnabled(account.id, enabled)
                                    },
                                )
                            }
                        }
                    }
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
                    if (ui.notificationsEnabled) {
                        TextButton(onClick = viewModel::testNotification) {
                            Text("Проверить уведомление")
                        }
                        TextButton(onClick = { openNotificationSettings(context) }) {
                            Text("Настройки уведомлений Android")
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
                    OutlinedButton(
                        onClick = onOpenDiagnostics,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text("Диагностика")
                    }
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

private fun openNotificationSettings(context: Context) {
    runCatching {
        val intent = Intent(AndroidSettings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(AndroidSettings.EXTRA_APP_PACKAGE, context.packageName)
        context.startActivity(intent)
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
