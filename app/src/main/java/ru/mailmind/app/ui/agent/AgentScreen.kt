@file:OptIn(ExperimentalMaterial3Api::class)

package ru.mailmind.app.ui.agent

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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ru.mailmind.app.model.MailCategory
import ru.mailmind.app.repository.AgentRepository
import ru.mailmind.app.ui.CategoryBadge
import ru.mailmind.app.ui.ErrorBanner
import ru.mailmind.app.ui.LabeledSwitchRow
import ru.mailmind.app.ui.SectionHeader

@Composable
fun AgentScreen(
    viewModel: AgentViewModel,
    onOpenSettings: () -> Unit,
) {
    val accountCount by viewModel.accountCount.collectAsStateWithLifecycle()
    val unclassified by viewModel.unclassifiedCount.collectAsStateWithLifecycle()
    val localCount by viewModel.localClassifiedCount.collectAsStateWithLifecycle()
    val categoryCounts by viewModel.categoryCounts.collectAsStateWithLifecycle()
    val autoProcess by viewModel.autoProcess.collectAsStateWithLifecycle()
    val autoSort by viewModel.autoSort.collectAsStateWithLifecycle()
    val aiActive by viewModel.aiActive.collectAsStateWithLifecycle()
    val aiModel by viewModel.aiModel.collectAsStateWithLifecycle()
    val processing by viewModel.processing.collectAsStateWithLifecycle()
    val statusMessage by viewModel.statusMessage.collectAsStateWithLifecycle()
    val errorMessage by viewModel.errorMessage.collectAsStateWithLifecycle()
    val undoAvailable by viewModel.undoAvailable.collectAsStateWithLifecycle()
    var showAutoSortDialog by remember { mutableStateOf(false) }
    var showSortAllDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.reloadSettings()
    }

    val pending = unclassified + if (aiActive) localCount else 0
    val classified = categoryCounts.values.sum()

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = { TopAppBar(title = { Text("ИИ-сортировка") }) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (aiActive) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                ),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = if (aiActive) "ИИ подключён" else "Локальный фильтр",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = if (aiActive) {
                            "Модель: $aiModel. Агент определяет категорию, важность 0–100, " +
                                "необходимость ответа и краткую суть письма."
                        } else {
                            "ИИ пока не настроен. Письма размечаются локальными правилами " +
                                "на устройстве и никуда не отправляются."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (!aiActive) {
                        OutlinedButton(onClick = onOpenSettings) {
                            Text("Настроить ИИ")
                        }
                    }
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "Очередь разбора во всех ящиках",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        StatBlock(
                            title = "Ждут разбора",
                            value = pending.toString(),
                            modifier = Modifier.weight(1f),
                        )
                        StatBlock(
                            title = "Размечено",
                            value = classified.toString(),
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (aiActive && localCount > 0) {
                        Text(
                            text = "Среди ожидающих $localCount писем размечены локально — " +
                                "ИИ уточнит их при следующем запуске.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Button(
                        onClick = viewModel::processNow,
                        enabled = !processing && pending > 0 && accountCount > 0,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        if (processing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                            Text("  Обрабатываем…")
                        } else {
                            Text(
                                when {
                                    pending == 0 -> "Нет писем для разбора"
                                    aiActive -> "Разобрать с ИИ"
                                    else -> "Разобрать локально"
                                },
                            )
                        }
                    }
                    if (processing) {
                        Text(
                            text = "Идёт обработка. Это может занять до минуты.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    statusMessage?.let { status ->
                        Text(
                            text = status,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    errorMessage?.let { error ->
                        ErrorBanner(text = error)
                    }
                }
            }

            SectionHeader(text = "Автоматизация")
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
            ) {
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    LabeledSwitchRow(
                        title = "Автообработка после синхронизации",
                        subtitle = "Разбирать новые письма сразу после получения.",
                        checked = autoProcess,
                        onCheckedChange = viewModel::setAutoProcess,
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    LabeledSwitchRow(
                        title = "Автосортировка по папкам",
                        subtitle = if (aiActive) {
                            "Переносить подходящие письма в выбранные папки на сервере."
                        } else {
                            "Сейчас не действует: сначала настройте ИИ."
                        },
                        checked = autoSort,
                        onCheckedChange = { enabled ->
                            if (enabled) {
                                showAutoSortDialog = true
                            } else {
                                viewModel.setAutoSort(false)
                            }
                        },
                        enabled = aiActive || autoSort,
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    OutlinedButton(
                        onClick = { showSortAllDialog = true },
                        enabled = !processing && accountCount > 0,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text("Разложить уже размеченные")
                    }
                    Text(
                        text = "Однократно разложить письма, которые ИИ уже разметил, " +
                            "во всех подключённых ящиках.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 10.dp),
                    )
                    OutlinedButton(
                        onClick = viewModel::undoLastAutoSort,
                        enabled = !processing && undoAvailable && accountCount > 0,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text("Вернуть последнюю партию")
                    }
                    Text(
                        text = "Вернёт во «Входящие» письма, которые последняя автосортировка " +
                            "перенесла в одном ящике. Кнопка недоступна, пока сортировка " +
                            "не переносила письма; следующая сортировка заменяет запись.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp, bottom = 10.dp),
                    )
                }
            }
            Text(
                text = "Автосортировка переносит только письма без необходимости ответа, " +
                    "с важностью ниже ${AgentRepository.IMPORTANT_THRESHOLD} и уверенностью ИИ " +
                    "не ниже ${(AgentRepository.AUTO_SORT_MIN_CONFIDENCE * 100).toInt()}%. " +
                    "Спам, важные письма и письма с вопросом остаются во «Входящих». " +
                    "ИИ никогда не удаляет и не отправляет письма.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "Куда складывать письма, настраивается в «Настройках» → " +
                    "«Сортировка по папкам». По умолчанию используется группа MailMind " +
                    "под «Входящими» (INBOX/MailMind/…); для Яндекса её дочерние папки " +
                    "получают короткие ASCII-имена.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            SectionHeader(text = "Категории во «Входящих»")
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    MailCategory.entries.forEach { category ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CategoryBadge(category)
                            Spacer(Modifier.weight(1f))
                            Text(
                                text = (categoryCounts[category] ?: 0).toString(),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAutoSortDialog) {
        AlertDialog(
            onDismissRequest = { showAutoSortDialog = false },
            title = { Text("Включить автосортировку?") },
            text = {
                Text(
                    "ИИ будет переносить подходящие письма из «Входящих» в папки, выбранные " +
                        "в настройках сортировки. Если для категории не выбрана существующая " +
                        "папка, используется группа MailMind под «Входящими». " +
                        "Останутся на месте спам, важные письма, " +
                        "письма, требующие ответа, и письма с неуверенной классификацией. " +
                        "Уже размеченные письма во всех ящиках будут разложены сразу. " +
                        "Письма не удаляются и не отправляются.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showAutoSortDialog = false
                        viewModel.setAutoSort(true)
                        viewModel.applySortToAllAccounts()
                    },
                ) {
                    Text("Включить")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAutoSortDialog = false }) { Text("Отмена") }
            },
        )
    }

    if (showSortAllDialog) {
        AlertDialog(
            onDismissRequest = { showSortAllDialog = false },
            title = { Text("Разложить размеченные письма?") },
            text = {
                Text(
                    "Приложение перенесёт письма, которые ИИ уже разметил и которые подходят под " +
                        "правила автосортировки. Важные письма, спам и письма с вопросом " +
                        "останутся во «Входящих». Недостающие папки MailMind под «Входящими» " +
                        "будут созданы, если категории не назначены на существующие папки. " +
                        "Письма не удаляются и не отправляются.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showSortAllDialog = false
                        viewModel.applySortToAllAccounts()
                    },
                ) {
                    Text("Разложить")
                }
            },
            dismissButton = {
                TextButton(onClick = { showSortAllDialog = false }) { Text("Отмена") }
            },
        )
    }
}

@Composable
private fun StatBlock(title: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = title,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
