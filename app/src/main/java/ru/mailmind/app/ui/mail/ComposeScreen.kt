@file:OptIn(ExperimentalMaterial3Api::class)

package ru.mailmind.app.ui.mail

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import ru.mailmind.app.AppContainer
import ru.mailmind.app.ui.ErrorBanner
import ru.mailmind.app.ui.viewModelFactory

@Composable
fun ComposeScreen(
    container: AppContainer,
    initialTo: String,
    initialCc: String = "",
    initialBody: String = "",
    initialSubject: String,
    inReplyTo: String,
    onBack: () -> Unit,
    onSent: () -> Unit,
    initialDraftId: Long? = null,
) {
    val viewModel: ComposeViewModel = viewModel(
        factory = viewModelFactory {
            ComposeViewModel(
                container = container,
                initialTo = initialTo,
                initialCc = initialCc,
                initialBody = initialBody,
                initialSubject = initialSubject,
                inReplyTo = inReplyTo.ifBlank { null },
                initialDraftId = initialDraftId,
            )
        },
    )
    val to by viewModel.to.collectAsStateWithLifecycle()
    val cc by viewModel.cc.collectAsStateWithLifecycle()
    val bcc by viewModel.bcc.collectAsStateWithLifecycle()
    val subject by viewModel.subject.collectAsStateWithLifecycle()
    val body by viewModel.body.collectAsStateWithLifecycle()
    val sending by viewModel.sending.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val sent by viewModel.sent.collectAsStateWithLifecycle()
    val account by viewModel.activeAccount.collectAsStateWithLifecycle()
    val replying by viewModel.replying.collectAsStateWithLifecycle()
    val loadingDraft by viewModel.loadingDraft.collectAsStateWithLifecycle()
    val savingDraft by viewModel.savingDraft.collectAsStateWithLifecycle()
    val generatingReply by viewModel.generatingReply.collectAsStateWithLifecycle()
    val draftStatus by viewModel.draftStatus.collectAsStateWithLifecycle()
    val exitError by viewModel.exitError.collectAsStateWithLifecycle()
    var confirmAiReplace by remember { mutableStateOf(false) }

    LaunchedEffect(sent) {
        if (sent) onSent()
    }
    LaunchedEffect(Unit) {
        viewModel.close.collect { onBack() }
    }
    BackHandler(enabled = !sending) { viewModel.exit() }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        when {
                            loadingDraft -> "Черновик"
                            replying -> "Ответ"
                            else -> "Новое письмо"
                        },
                    )
                },
                navigationIcon = {
                    IconButton(onClick = viewModel::exit, enabled = !sending) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Назад")
                    }
                },
                actions = {
                    IconButton(onClick = viewModel::send, enabled = !sending && !loadingDraft) {
                        if (sending) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Icon(Icons.Filled.Send, contentDescription = "Отправить")
                        }
                    }
                },
            )
        },
    ) { padding ->
        if (loadingDraft) {
            Box(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .imePadding()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (account != null) {
                    Text(
                        text = "От: ${account?.email.orEmpty()}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (replying) {
                    Text(
                        text = "Это ответ на выбранное письмо.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                OutlinedTextField(
                    value = to,
                    onValueChange = viewModel::updateTo,
                    label = { Text("Кому") },
                    placeholder = { Text("name@example.com; second@example.com") },
                    singleLine = true,
                    enabled = !sending && !generatingReply,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = cc,
                    onValueChange = viewModel::updateCc,
                    label = { Text("Копия (Cc)") },
                    placeholder = { Text("Необязательно") },
                    singleLine = true,
                    enabled = !sending && !generatingReply,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = bcc,
                    onValueChange = viewModel::updateBcc,
                    label = { Text("Скрытая копия (Bcc)") },
                    placeholder = { Text("Необязательно") },
                    singleLine = true,
                    enabled = !sending && !generatingReply,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = subject,
                    onValueChange = viewModel::updateSubject,
                    label = { Text("Тема") },
                    singleLine = true,
                    enabled = !sending && !generatingReply,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = body,
                    onValueChange = viewModel::updateBody,
                    label = { Text("Текст письма") },
                    enabled = !sending && !generatingReply,
                    minLines = 8,
                    maxLines = 20,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (replying) {
                    OutlinedButton(
                        onClick = {
                            if (body.isNotBlank()) confirmAiReplace = true
                            else viewModel.generateAiReply()
                        },
                        enabled = !sending && !generatingReply && !savingDraft,
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        if (generatingReply) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                            )
                            Text("  ИИ готовит ответ…")
                        } else {
                            Text("Предложить ответ ИИ")
                        }
                    }
                    Text(
                        text = "ИИ подготовит только текст черновика. Он не отправляется " +
                            "автоматически: проверьте и отредактируйте его перед отправкой.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                draftStatus?.let { status ->
                    Text(
                        text = status,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (error != null) {
                    ErrorBanner(text = error.orEmpty())
                }
                OutlinedButton(
                    onClick = viewModel::saveDraft,
                    enabled = !sending && !savingDraft && !generatingReply,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    if (savingDraft) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                        )
                        Text("  Сохраняем черновик…")
                    } else {
                        Text("Сохранить черновик")
                    }
                }
                Button(
                    onClick = viewModel::send,
                    enabled = !sending && !loadingDraft,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    if (sending) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                        Text("  Отправляем…")
                    } else {
                        Text("Отправить")
                    }
                }
                Text(
                    text = "Черновик сохраняется в папке «Черновики» на сервере автоматически " +
                        "после паузы в наборе и при выходе. Недописанные поля в отправку не идут. " +
                        "Письмо уходит через SMTP-сервер активного ящика.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    if (confirmAiReplace) {
        AlertDialog(
            onDismissRequest = { confirmAiReplace = false },
            title = { Text("Заменить текст письма?") },
            text = {
                Text(
                    "В поле уже есть текст. ИИ подготовит новый черновик ответа и заменит его. " +
                        "После генерации текст можно отредактировать.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmAiReplace = false
                        viewModel.generateAiReply()
                    },
                ) {
                    Text("Заменить")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmAiReplace = false }) { Text("Отмена") }
            },
        )
    }

    exitError?.let { problem ->
        AlertDialog(
            onDismissRequest = viewModel::dismissExitError,
            title = { Text("Черновик не сохранён") },
            text = {
                Text(
                    "$problem\n\nВыйти без сохранения? Несохранённые изменения будут потеряны.",
                )
            },
            confirmButton = {
                TextButton(onClick = viewModel::discardAndExit) {
                    Text("Выйти без сохранения", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissExitError) { Text("Остаться") }
            },
        )
    }
}
