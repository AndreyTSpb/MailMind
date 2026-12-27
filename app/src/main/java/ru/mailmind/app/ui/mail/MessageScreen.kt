@file:OptIn(ExperimentalMaterial3Api::class)

package ru.mailmind.app.ui.mail

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.graphics.Color as AndroidColor
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.core.content.FileProvider
import kotlinx.coroutines.launch
import ru.mailmind.app.repository.DownloadedAttachment
import ru.mailmind.app.mail.HtmlEmailDocument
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
    onReplyAll: (to: String, cc: String, subject: String, inReplyTo: String) -> Unit,
    onForward: (subject: String, body: String) -> Unit,
) {
    val viewModel: MessageViewModel = viewModel(
        key = "message-$messageId",
        factory = viewModelFactory { MessageViewModel(container, messageId) },
    )
    val message by viewModel.message.collectAsStateWithLifecycle()
    val folders by viewModel.folders.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val ownEmail by viewModel.ownEmail.collectAsStateWithLifecycle()
    val htmlContent by viewModel.htmlContent.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    var showMoveSheet by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var downloadingAttachment by remember { mutableStateOf<Int?>(null) }
    var downloadedAttachments by remember { mutableStateOf<Map<Int, DownloadedAttachment>>(emptyMap()) }
    var showRemoteImages by remember { mutableStateOf(false) }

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
                    val html = htmlContent
                    if (html.isNullOrBlank()) {
                        SelectionContainer {
                            Text(
                                text = current.bodyText.ifBlank { "(Текст письма пуст)" },
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        }
                    } else {
                        if (!showRemoteImages) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Внешние изображения заблокированы. " +
                                        "Отправитель узнает, что письмо открыли, если их загрузить.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = { showRemoteImages = true }) {
                                    Text("Показать картинки")
                                }
                            }
                        }
                        val preparedHtml = remember(html, showRemoteImages) {
                            HtmlEmailDocument.prepare(html, allowRemoteImages = showRemoteImages)
                        }
                        AndroidView(
                            modifier = Modifier.fillMaxWidth().height(460.dp),
                            factory = { viewContext ->
                                WebView(viewContext).apply {
                                    setBackgroundColor(AndroidColor.WHITE)
                                    settings.javaScriptEnabled = false
                                    settings.allowFileAccess = false
                                    settings.allowContentAccess = false
                                    settings.domStorageEnabled = false
                                    settings.loadsImagesAutomatically = true
                                    webViewClient = object : WebViewClient() {
                                        override fun shouldOverrideUrlLoading(
                                            view: WebView?,
                                            request: WebResourceRequest?,
                                        ): Boolean {
                                            val url = request?.url?.toString().orEmpty()
                                            if (url.startsWith("http://") ||
                                                url.startsWith("https://") ||
                                                url.startsWith("mailto:")
                                            ) {
                                                runCatching {
                                                    viewContext.startActivity(
                                                        Intent(Intent.ACTION_VIEW, Uri.parse(url))
                                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                                    )
                                                }
                                            }
                                            return true
                                        }
                                    }
                                }
                            },
                            update = { webView ->
                                if (webView.tag != preparedHtml) {
                                    webView.tag = preparedHtml
                                    webView.loadDataWithBaseURL(
                                        null,
                                        preparedHtml,
                                        "text/html",
                                        "utf-8",
                                        null,
                                    )
                                }
                            },
                        )
                        if (showRemoteImages) {
                            Text(
                                text = "Внешние изображения загружены. Ссылки открываются только по нажатию.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (current.attachmentNames.isNotEmpty()) {
                        HorizontalDivider()
                        Text(
                            text = "Вложения",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        current.attachmentNames.forEachIndexed { index, name ->
                            val downloaded = downloadedAttachments[index]
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                when {
                                    downloadingAttachment == index -> CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                    )
                                    downloaded != null -> {
                                        TextButton(onClick = {
                                            if (!openAttachment(context, downloaded)) {
                                                scope.launch {
                                                    snackbarHostState.showSnackbar(
                                                        "Нет приложения для открытия этого файла.",
                                                    )
                                                }
                                            }
                                        }) {
                                            Text("Открыть")
                                        }
                                        TextButton(onClick = {
                                            if (!shareAttachment(context, downloaded)) {
                                                scope.launch {
                                                    snackbarHostState.showSnackbar(
                                                        "Нет приложения для отправки этого файла.",
                                                    )
                                                }
                                            }
                                        }) {
                                            Text("Поделиться")
                                        }
                                    }
                                    else -> TextButton(
                                        onClick = {
                                            if (downloadingAttachment != null) return@TextButton
                                            downloadingAttachment = index
                                            scope.launch {
                                                val result = viewModel.downloadAttachment(index)
                                                downloadingAttachment = null
                                                result.onSuccess { attachment ->
                                                    downloadedAttachments = downloadedAttachments + (index to attachment)
                                                }.onFailure { error ->
                                                    snackbarHostState.showSnackbar(
                                                        error.message ?: "Не удалось скачать вложение.",
                                                    )
                                                }
                                            }
                                        },
                                    ) {
                                        Text("Скачать")
                                    }
                                }
                            }
                        }
                        Text(
                            text = "Файлы скачиваются только по нажатию и сохраняются в личной папке " +
                                "приложения. Размер одного вложения — до 25 МБ.",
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedButton(
                            onClick = {
                                onReplyAll(
                                    current.fromAddress,
                                    replyAllCc(current, ownEmail),
                                    replySubject(current.subject),
                                    current.messageId,
                                )
                            },
                            enabled = !busy && current.fromAddress.isNotBlank(),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Ответить всем")
                        }
                        OutlinedButton(
                            onClick = {
                                onForward(forwardSubject(current.subject), forwardBody(current))
                            },
                            enabled = !busy,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Переслать")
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

private fun replyAllCc(message: MessageEntity, ownEmail: String?): String {
    val excluded = setOf(message.fromAddress.trim().lowercase(), ownEmail.orEmpty().trim().lowercase())
        .filter { it.isNotEmpty() }
        .toSet()
    val seen = mutableSetOf<String>()
    return (message.to.split(',', ';') + message.cc.split(',', ';'))
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .filter { raw ->
            val lower = raw.lowercase()
            val address = lower.substringAfterLast('<').trimEnd('>').trim().ifBlank { lower }
            address !in excluded && seen.add(address)
        }
        .joinToString(", ")
}

private fun forwardSubject(subject: String): String {
    val trimmed = subject.trim()
    if (trimmed.isEmpty()) return "Fwd:"
    val lower = trimmed.lowercase()
    return if (lower.startsWith("fwd:") || lower.startsWith("fw:")) trimmed else "Fwd: $trimmed"
}

private fun forwardBody(message: MessageEntity): String = buildString {
    append("\n\n---------- Пересланное письмо ----------\n")
    append("От: ").append(messageSenderLabel(message)).append(" <").append(message.fromAddress).append(">\n")
    append("Дата: ").append(formatFullDate(message.receivedAt)).append("\n")
    if (message.to.isNotBlank()) append("Кому: ").append(message.to).append("\n")
    append("Тема: ").append(message.subject.ifBlank { "(без темы)" }).append("\n\n")
    append(message.bodyText)
}

private fun attachmentUri(context: Context, attachment: DownloadedAttachment): Uri =
    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", attachment.file)

private fun openAttachment(context: Context, attachment: DownloadedAttachment): Boolean = try {
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(attachmentUri(context, attachment), attachment.mimeType)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    context.startActivity(Intent.createChooser(intent, "Открыть вложение"))
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: Exception) {
    false
}

private fun shareAttachment(context: Context, attachment: DownloadedAttachment): Boolean = try {
    val intent = Intent(Intent.ACTION_SEND)
        .setType(attachment.mimeType)
        .putExtra(Intent.EXTRA_STREAM, attachmentUri(context, attachment))
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    context.startActivity(Intent.createChooser(intent, "Поделиться вложением"))
    true
} catch (_: Exception) {
    false
}
