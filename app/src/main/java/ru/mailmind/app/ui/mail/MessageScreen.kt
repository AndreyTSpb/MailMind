@file:OptIn(ExperimentalMaterial3Api::class)

package ru.mailmind.app.ui.mail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import ru.mailmind.app.AppContainer
import ru.mailmind.app.data.MessageEntity
import ru.mailmind.app.model.MailCategory
import ru.mailmind.app.ui.CategoryBadge
import ru.mailmind.app.ui.LoadingScreen
import ru.mailmind.app.ui.folderDisplayName
import ru.mailmind.app.ui.formatFullDate
import ru.mailmind.app.ui.importanceLabel
import ru.mailmind.app.ui.messageSenderLabel
import ru.mailmind.app.ui.viewModelFactory

@Composable
fun MessageScreen(
    container: AppContainer,
    messageId: Long,
    onBack: () -> Unit,
    onReply: (to: String, subject: String, inReplyTo: String) -> Unit,
) {
    val viewModel: MessageViewModel = viewModel(
        key = "message-$messageId",
        factory = viewModelFactory { MessageViewModel(container, messageId) },
    )
    val message by viewModel.message.collectAsStateWithLifecycle()
    val folders by viewModel.folders.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showMoveSheet by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is MessageEvent.Error -> snackbarHostState.showSnackbar(event.message)
                MessageEvent.Finished -> onBack()
            }
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text("Письмо") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Назад")
                    }
                },
                actions = {
                    val flagged = message?.isFlagged == true
                    IconButton(onClick = viewModel::toggleFlag, enabled = !busy) {
                        Icon(
                            imageVector = Icons.Filled.Star,
                            contentDescription = if (flagged) "Снять отметку" else "Отметить",
                            tint = if (flagged) Color(0xFFF59E0B) else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { showDeleteDialog = true }, enabled = !busy) {
                        Icon(Icons.Filled.Delete, contentDescription = "Удалить")
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        val current = message
        if (current == null) {
            Box(modifier = Modifier.fillMaxSize().padding(padding)) {
                LoadingScreen()
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) {
                if (busy) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = current.subject.ifBlank { "(без темы)" },
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CategoryBadge(current.categoryEnum)
                        if (current.isClassified) {
                            Text(
                                text = "${importanceLabel(current.importance)} · ${current.importance}/100",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (current.importance >= 70) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                        if (current.needsReply) {
                            Text(
                                text = "Нужен ответ",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }

                    if (current.isClassified) {
                        AiSummaryCard(current)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Top,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = messageSenderLabel(current),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            if (current.fromAddress.isNotBlank()) {
                                Text(
                                    text = current.fromAddress,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (current.to.isNotBlank()) {
                                Text(
                                    text = "Кому: ${current.to}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Text(
                            text = formatFullDate(current.receivedAt),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    HorizontalDivider()
                    SelectionContainer {
                        Text(
                            text = current.bodyText.ifBlank { "(Текст письма пуст)" },
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                    if (current.attachmentNames.isNotEmpty()) {
                        HorizontalDivider()
                        Text(
                            text = "Вложения",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        current.attachmentNames.forEach { name ->
                            Text(
                                text = "• $name",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                        Text(
                            text = "В этой версии вложения показаны списком; скачивание появится позже.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = {
                                onReply(
                                    current.fromAddress,
                                    replySubject(current.subject),
                                    current.messageId,
                                )
                            },
                            enabled = !busy,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                Icons.Filled.Send,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Text("  Ответить")
                        }
                        OutlinedButton(
                            onClick = { showMoveSheet = true },
                            enabled = !busy,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Переместить")
                        }
                    }
                }
            }
        }
    }

    if (showMoveSheet) {
        ModalBottomSheet(onDismissRequest = { showMoveSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .navigationBarsPadding()
                    .padding(bottom = 20.dp),
            ) {
                Text(
                    text = "Переместить в папку",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
                val currentFolder = message?.folder
                val targets = folders.filter { it.name != currentFolder }
                if (targets.isEmpty()) {
                    Text(
                        text = "Других папок пока нет.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                }
                targets.forEach { folder ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !busy) {
                                showMoveSheet = false
                                viewModel.move(folder.name)
                            }
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = folderDisplayName(folder),
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        if (folder.unreadCount > 0) {
                            Text(
                                text = folder.unreadCount.toString(),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text("Удалить письмо?") },
            text = {
                Text("Письмо будет перемещено в «Корзину». Если оно уже там — удалено безвозвратно.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteDialog = false
                        viewModel.delete()
                    },
                ) {
                    Text("Удалить", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) { Text("Отмена") }
            },
        )
    }
}

@Composable
private fun AiSummaryCard(message: MessageEntity) {
    val category = message.categoryEnum ?: MailCategory.OTHER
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
                text = "Кратко: ${category.title}",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = message.summary?.takeIf { it.isNotBlank() } ?: message.snippet,
                style = MaterialTheme.typography.bodyMedium,
            )
            if (!message.reason.isNullOrBlank()) {
                Text(
                    text = "Почему: ${message.reason}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val source = if (message.classificationSource == "AI") "ИИ" else "локальный фильтр"
            val confidence = message.confidence?.let { ", уверенность ${(it * 100).toInt()}%" }.orEmpty()
            Text(
                text = "Источник: $source$confidence",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun replySubject(subject: String): String {
    val trimmed = subject.trim()
    if (trimmed.isEmpty()) return "Re:"
    val lower = trimmed.lowercase()
    return if (lower.startsWith("re:") || lower.startsWith("re :") || lower.startsWith("ответ:")) {
        trimmed
    } else {
        "Re: $trimmed"
    }
}
