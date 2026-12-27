package ru.mailmind.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiagnosticsScreen(
    viewModel: DiagnosticsViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text("Диагностика") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Назад")
                    }
                },
                actions = {
                    IconButton(onClick = viewModel::refresh, enabled = !state.loading) {
                        if (state.loading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Icon(Icons.Filled.Refresh, contentDescription = "Обновить диагностику")
                        }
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
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            state.error?.let { ErrorBanner(text = it) }
            val data = state.data
            if (data == null) {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 40.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }
                return@Column
            }

            SectionHeader(text = "Сводка")
            DiagnosticsCard {
                DiagLine("Версия", "MailMind ${data.appVersion}")
                DiagLine("Сформировано", formatFullDate(data.generatedAt))
                DiagLine("Аккаунтов", data.accounts.size.toString())
                DiagLine("Папок", data.totalFolders.toString())
                DiagLine("Писем в локальной базе", data.totalMessages.toString())
            }

            SectionHeader(text = "Синхронизация")
            DiagnosticsCard {
                DiagLine(
                    "Push (IMAP IDLE)",
                    when {
                        !data.idleSync -> "выключен в настройках"
                        !data.pushRunning -> "служба не запущена"
                        data.pushError != null -> "ошибка: ${data.pushError}"
                        data.pushTotal == 0 -> "запускается"
                        else -> "подключено ${data.pushConnected} из ${data.pushTotal}"
                    },
                )
                DiagLine("Фоновая проверка", if (data.backgroundSync) "включена, ~15 минут" else "выключена")
                DiagLine("Автообработка после синхронизации", if (data.autoProcess) "включена" else "выключена")
                DiagLine("Автосортировка", if (data.autoSort) "включена" else "выключена")
            }

            SectionHeader(text = "Уведомления")
            DiagnosticsCard {
                DiagLine("Уведомления", if (data.notificationsEnabled) "включены" else "выключены")
                DiagLine(
                    "Группировка",
                    if (data.notificationsGrouped) "одно сводное на несколько писем" else "отдельно на каждое письмо",
                )
                DiagLine(
                    "Тихие часы",
                    if (data.quietHoursEnabled) {
                        "${minutesLabel(data.quietStartMinutes)}–${minutesLabel(data.quietEndMinutes)}"
                    } else {
                        "выключены"
                    },
                )
            }

            SectionHeader(text = "Последняя автосортировка")
            DiagnosticsCard {
                val account = data.lastAutoSortAccount
                if (account != null && data.lastAutoSortCount > 0) {
                    DiagLine("Ящик", account)
                    DiagLine("Писем в последней партии", data.lastAutoSortCount.toString())
                } else {
                    Text(
                        text = "Сохранённой партии для возврата нет.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            SectionHeader(text = "Ящики")
            data.accounts.forEach { account ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = account.email,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = account.provider,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        DiagLine(
                            "Последняя синхронизация",
                            account.lastSyncAt?.let { formatFullDate(it) } ?: "ещё не было",
                        )
                        account.lastSyncError?.takeIf { it.isNotBlank() }?.let { error ->
                            Text(
                                text = "Ошибка: $error",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        DiagLine(
                            "Папок",
                            "${account.folderCount} (системных ${account.systemFolderCount}, " +
                                "пользовательских ${account.userFolderCount})",
                        )
                        DiagLine(
                            "Системные роли",
                            account.systemRoles.takeIf { it.isNotEmpty() }?.joinToString(", ")
                                ?: "не распознаны",
                        )
                        DiagLine("Разделитель иерархии", account.separator ?: "не определён")
                        DiagLine("Настроено категорий сортировки", "${account.configuredMappings} из 6")
                        DiagLine(
                            "Писем локально",
                            "${account.messageCount}, непрочитанных ${account.unreadCount}",
                        )
                    }
                }
            }
            Text(
                text = "Пароли, API-ключи и содержимое писем в диагностику не выводятся.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun DiagnosticsCard(content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            content()
        }
    }
}

@Composable
private fun DiagLine(label: String, value: String) {
    Column {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

private fun minutesLabel(minutes: Int): String {
    val normalized = Math.floorMod(minutes, 24 * 60)
    return "%02d:%02d".format(normalized / 60, normalized % 60)
}
