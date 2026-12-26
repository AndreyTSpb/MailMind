@file:OptIn(ExperimentalMaterial3Api::class)

package ru.mailmind.app.ui.mail

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import ru.mailmind.app.data.AccountEntity
import ru.mailmind.app.data.FolderEntity
import ru.mailmind.app.data.MessageEntity
import ru.mailmind.app.model.FolderRole
import ru.mailmind.app.model.MailCategory
import ru.mailmind.app.repository.MailRepository
import ru.mailmind.app.ui.CategoryBadge
import ru.mailmind.app.ui.EmptyState
import ru.mailmind.app.ui.ErrorBanner
import ru.mailmind.app.ui.FolderTreeRow
import ru.mailmind.app.ui.buildFolderTreeRows
import ru.mailmind.app.ui.categoryColor
import ru.mailmind.app.ui.folderDisplayName
import ru.mailmind.app.ui.formatMailDate
import ru.mailmind.app.ui.importanceLabel
import ru.mailmind.app.ui.messageSenderLabel

@Composable
fun MailScreen(
    viewModel: MailViewModel,
    onOpenMessage: (Long) -> Unit,
    onCompose: () -> Unit,
    onEditDraft: (Long) -> Unit,
    onOpenAgent: () -> Unit,
    onAddAccount: () -> Unit,
) {
    val accounts by viewModel.accounts.collectAsStateWithLifecycle()
    val account by viewModel.activeAccount.collectAsStateWithLifecycle()
    val folders by viewModel.folders.collectAsStateWithLifecycle()
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val selectedFolder by viewModel.selectedFolder.collectAsStateWithLifecycle()
    val selectedCategory by viewModel.selectedCategory.collectAsStateWithLifecycle()
    val categoryCounts by viewModel.categoryCounts.collectAsStateWithLifecycle()
    val pendingCount by viewModel.inboxPendingCount.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val searchActive by viewModel.searchActive.collectAsStateWithLifecycle()
    val syncing by viewModel.syncing.collectAsStateWithLifecycle()
    val clearingFolder by viewModel.clearingFolder.collectAsStateWithLifecycle()
    val folderSeparator by viewModel.folderSeparator.collectAsStateWithLifecycle()

    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    var messageToDeletePermanently by remember { mutableStateOf<MessageEntity?>(null) }
    var folderToClear by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        viewModel.events.collect { snackbarHostState.showSnackbar(it) }
    }
    LaunchedEffect(Unit) {
        viewModel.undoRequests.collect { request ->
            val result = snackbarHostState.showSnackbar(
                message = "Письмо перемещено в «Корзину»",
                actionLabel = "Вернуть",
                duration = SnackbarDuration.Long,
            )
            if (result == SnackbarResult.ActionPerformed) {
                viewModel.undoDelete(request.messageId, request.originalFolder)
            }
        }
    }

    val selectedFolderEntity = folders.firstOrNull { it.name == selectedFolder }
    val isDraftFolder = selectedFolderEntity?.roleEnum == FolderRole.DRAFTS
    val isTrashFolder = selectedFolderEntity?.roleEnum == FolderRole.TRASH
    val isSpamFolder = selectedFolderEntity?.roleEnum == FolderRole.SPAM
    val folderRows = remember(folders, folderSeparator) {
        buildFolderTreeRows(folders, folderSeparator?.firstOrNull())
    }
    val title = folderRows.firstOrNull { it.folder.name == selectedFolder }?.label
        ?: selectedFolderEntity?.let { folderDisplayName(it) }
        ?: if (selectedFolder == MailRepository.INBOX) {
            FolderRole.INBOX.title
        } else {
            selectedFolder
        }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            DrawerContent(
                accounts = accounts,
                activeAccount = account,
                folderRows = folderRows,
                selectedFolder = selectedFolder,
                onAccountSelected = {
                    viewModel.onAccountSelected(it)
                    scope.launch { drawerState.close() }
                },
                onFolderSelected = {
                    viewModel.selectFolder(it)
                    scope.launch { drawerState.close() }
                },
                onAddAccount = {
                    scope.launch { drawerState.close() }
                    onAddAccount()
                },
            )
        },
    ) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = { scope.launch { drawerState.open() } }) {
                            Icon(Icons.Filled.Menu, contentDescription = "Меню и папки")
                        }
                    },
                    title = {
                        Column {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (account != null) {
                                Text(
                                    text = account?.email.orEmpty(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    },
                    actions = {
                        IconButton(onClick = viewModel::toggleSearch) {
                            Icon(
                                imageVector = if (searchActive) Icons.Filled.Close else Icons.Filled.Search,
                                contentDescription = if (searchActive) "Закрыть поиск" else "Поиск",
                            )
                        }
                        IconButton(onClick = viewModel::refresh, enabled = !syncing) {
                            if (syncing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp,
                                )
                            } else {
                                Icon(Icons.Filled.Refresh, contentDescription = "Синхронизировать")
                            }
                        }
                    },
                )
            },
            floatingActionButton = {
                FloatingActionButton(onClick = onCompose) {
                    Icon(Icons.Filled.Edit, contentDescription = "Написать письмо")
                }
            },
            snackbarHost = { SnackbarHost(snackbarHostState) },
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) {
                if (syncing) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                account?.lastSyncError?.takeIf { it.isNotBlank() }?.let { error ->
                    ErrorBanner(
                        text = error,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
                if (searchActive) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = viewModel::onSearchQueryChange,
                        placeholder = { Text("Поиск по отправителю, теме и тексту") },
                        singleLine = true,
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(onClick = { viewModel.onSearchQueryChange("") }) {
                                    Icon(Icons.Filled.Close, contentDescription = "Очистить")
                                }
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                }
                CategoryChips(
                    selected = selectedCategory,
                    counts = categoryCounts,
                    onSelect = viewModel::selectCategory,
                )
                if (pendingCount > 0 && selectedFolder == MailRepository.INBOX) {
                    PendingCard(count = pendingCount, onOpenAgent = onOpenAgent)
                }
                if (isTrashFolder || isSpamFolder) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (clearingFolder == selectedFolder) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                            )
                            Spacer(Modifier.width(8.dp))
                        }
                        TextButton(
                            onClick = { folderToClear = selectedFolder },
                            enabled = clearingFolder != selectedFolder,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Delete,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(if (isTrashFolder) " Очистить Корзину" else " Очистить Спам")
                        }
                    }
                }
                if (messages.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        EmptyState(
                            title = when {
                                searchQuery.isNotBlank() -> "Ничего не найдено"
                                selectedCategory != null -> "В этой категории пока нет писем"
                                isDraftFolder -> "Черновиков нет"
                                isTrashFolder -> "Корзина пуста"
                                isSpamFolder -> "Спам пуст"
                                else -> "Писем нет"
                            },
                            subtitle = when {
                                searchQuery.isNotBlank() -> "Попробуйте изменить запрос."
                                selectedCategory != null -> "Снимите фильтр категории, чтобы увидеть все письма папки."
                                isDraftFolder -> "Нажмите «Написать», чтобы начать письмо. Черновик сохранится здесь автоматически."
                                isTrashFolder || isSpamFolder -> "В этой папке нет писем."
                                else -> "Нажмите «Проверить почту», чтобы забрать новые письма с сервера."
                            },
                            actionLabel = if (searchQuery.isBlank() && selectedCategory == null) {
                                "Проверить почту"
                            } else {
                                null
                            },
                            onAction = if (searchQuery.isBlank() && selectedCategory == null) {
                                viewModel::refresh
                            } else {
                                null
                            },
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 96.dp),
                    ) {
                        items(messages, key = { it.id }) { message ->
                            SwipeableMessageRow(
                                message = message,
                                isTrashFolder = isTrashFolder,
                                onClick = {
                                    if (isDraftFolder) onEditDraft(message.id)
                                    else onOpenMessage(message.id)
                                },
                                onSwipeDelete = {
                                    if (isTrashFolder) {
                                        messageToDeletePermanently = message
                                        false
                                    } else {
                                        viewModel.deleteFromList(message.id)?.await() ?: false
                                    }
                                },
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                    }
                }
            }
        }
    }

    messageToDeletePermanently?.let { message ->
        AlertDialog(
            onDismissRequest = { messageToDeletePermanently = null },
            title = { Text("Удалить письмо навсегда?") },
            text = {
                Text(
                    "Письмо уже находится в «Корзине». Оно будет удалено с сервера " +
                        "без возможности восстановления.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val id = message.id
                        messageToDeletePermanently = null
                        viewModel.deleteFromList(id)
                    },
                ) {
                    Text("Удалить навсегда", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { messageToDeletePermanently = null }) { Text("Отмена") }
            },
        )
    }

    folderToClear?.let { folderName ->
        val targetFolder = folders.firstOrNull { it.name == folderName }
        val targetIsTrash = targetFolder?.roleEnum == FolderRole.TRASH
        val folderTitle = targetFolder?.let { folderDisplayName(it) } ?: folderName
        val inProgress = clearingFolder == folderName
        AlertDialog(
            onDismissRequest = { if (!inProgress) folderToClear = null },
            title = {
                Text(if (targetIsTrash) "Очистить «Корзину»?" else "Очистить «Спам»?")
            },
            text = {
                Text(
                    "Все письма из папки «$folderTitle» будут удалены с сервера " +
                        "без возможности восстановления. Это действие нельзя отменить.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        folderToClear = null
                        viewModel.emptyFolder(folderName)
                    },
                    enabled = !inProgress,
                ) {
                    Text("Очистить", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { folderToClear = null }, enabled = !inProgress) {
                    Text("Отмена")
                }
            },
        )
    }
}

@Composable
private fun DrawerContent(
    accounts: List<AccountEntity>,
    activeAccount: AccountEntity?,
    folderRows: List<FolderTreeRow>,
    selectedFolder: String,
    onAccountSelected: (Long) -> Unit,
    onFolderSelected: (String) -> Unit,
    onAddAccount: () -> Unit,
) {
    ModalDrawerSheet(modifier = Modifier.width(320.dp)) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
            contentPadding = PaddingValues(vertical = 16.dp),
        ) {
            item {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                    Text(
                        text = "MailMind",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = "Умная сортировка почты",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item {
                Text(
                    text = "Ящики",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
            items(accounts, key = { it.id }) { account ->
                NavigationDrawerItem(
                    selected = account.id == activeAccount?.id,
                    onClick = { onAccountSelected(account.id) },
                    icon = { Icon(Icons.Filled.Person, contentDescription = null) },
                    label = {
                        Column {
                            Text(
                                text = account.email,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = account.providerEnum.title,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    modifier = Modifier.padding(vertical = 2.dp),
                )
            }
            item {
                NavigationDrawerItem(
                    selected = false,
                    onClick = onAddAccount,
                    icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                    label = { Text("Добавить ящик") },
                    modifier = Modifier.padding(vertical = 2.dp),
                )
            }
            item {
                Text(
                    text = "Папки",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
            items(folderRows, key = { it.folder.name }) { row ->
                val folder = row.folder
                Box(
                    modifier = Modifier.padding(start = (row.depth * 14).dp),
                ) {
                    NavigationDrawerItem(
                        selected = folder.name == selectedFolder,
                        onClick = { onFolderSelected(folder.name) },
                        icon = { Icon(folderIcon(folder), contentDescription = null) },
                        label = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = row.label,
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (row.hasChildren) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (folder.unreadCount > 0) {
                                    Text(
                                        text = folder.unreadCount.toString(),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        },
                        modifier = Modifier.padding(vertical = 1.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun CategoryChips(
    selected: MailCategory?,
    counts: Map<MailCategory, Int>,
    onSelect: (MailCategory?) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilterChip(
            selected = selected == null,
            onClick = { onSelect(null) },
            label = { Text("Все") },
        )
        MailCategory.entries.forEach { category ->
            val count = counts[category] ?: 0
            FilterChip(
                selected = selected == category,
                onClick = { onSelect(if (selected == category) null else category) },
                label = { Text(if (count > 0) "${category.title} $count" else category.title) },
            )
        }
    }
}

@Composable
private fun PendingCard(count: Int, onOpenAgent: () -> Unit) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ) {
        Row(
            modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Ожидают разбора: $count",
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = "Откройте ИИ-агента, чтобы разобрать письма.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            TextButton(onClick = onOpenAgent) { Text("Открыть") }
        }
    }
}

@Composable
private fun SwipeableMessageRow(
    message: MessageEntity,
    isTrashFolder: Boolean,
    onClick: () -> Unit,
    onSwipeDelete: suspend () -> Boolean,
) {
    val currentSwipeDelete by rememberUpdatedState(onSwipeDelete)
    val dismissState = rememberSwipeToDismissBoxState(
        // Удаляем только при полном свайпе влево. Короткий сдвиг возвращает строку.
        positionalThreshold = { totalDistance -> totalDistance * FULL_SWIPE_FRACTION },
    )
    val deleting = dismissState.currentValue == SwipeToDismissBoxValue.EndToStart
    LaunchedEffect(dismissState.currentValue) {
        if (dismissState.currentValue == SwipeToDismissBoxValue.EndToStart) {
            // Строка остаётся сдвинутой, пока идёт запрос к серверу. При ошибке
            // возвращаем её на место; после успеха она исчезнет из LazyColumn.
            val deleted = currentSwipeDelete()
            if (!deleted) {
                dismissState.reset()
            }
        }
    }
    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromStartToEnd = false,
        backgroundContent = {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.errorContainer)
                    .padding(horizontal = 20.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (deleting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                        Text(
                            text = "Удаление…",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    } else {
                        Text(
                            text = if (isTrashFolder) "Удалить навсегда" else "Удалить",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                        Icon(
                            imageVector = Icons.Filled.Delete,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                }
            }
        },
    ) {
        MessageRow(message = message, onClick = onClick)
    }
}

private const val FULL_SWIPE_FRACTION = 0.75f

@Composable
private fun MessageRow(message: MessageEntity, onClick: () -> Unit) {
    val unread = !message.isSeen
    val category = message.categoryEnum
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .background(
                if (unread) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.05f)
                } else {
                    Color.Transparent
                },
            )
            .mailRowTap(onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .padding(top = 6.dp)
                .size(8.dp)
                .clip(CircleShape)
                .background(if (unread) MaterialTheme.colorScheme.primary else Color.Transparent),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = messageSenderLabel(message),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (unread) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (message.isFlagged) {
                    Icon(
                        imageVector = Icons.Filled.Star,
                        contentDescription = "Отмечено",
                        tint = Color(0xFFF59E0B),
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    text = formatMailDate(message.receivedAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = message.subject.ifBlank { "(без темы)" },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (unread) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (category != null) {
                    Spacer(Modifier.width(6.dp))
                    CategoryBadge(category)
                }
            }
            val preview = message.summary?.takeIf { it.isNotBlank() } ?: message.snippet
            if (preview.isNotBlank()) {
                Text(
                    text = preview,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (message.needsReply || message.importance >= 70 || message.hasAttachments) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (message.needsReply) {
                        Text(
                            text = "Нужен ответ",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (message.importance >= 70) {
                        Text(
                            text = importanceLabel(message.importance),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    if (message.hasAttachments) {
                        Text(
                            text = "Вложение",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Обрабатывает короткий тап, но не превращает горизонтальный свайп в открытие
 * письма: стандартный clickable в этой версии Compose срабатывал после свайпа.
 */
private fun Modifier.mailRowTap(onTap: () -> Unit): Modifier = this
    .semantics { onClick(label = "Открыть письмо") { onTap(); true } }
    .pointerInput(onTap) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            var moved = false
            var up = false
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                    moved = true
                }
                val isUp = change.changedToUpIgnoreConsumed()
                if (isUp || !change.pressed) {
                    up = isUp
                    break
                }
            }
            if (up && !moved) onTap()
        }
    }

private fun folderIcon(folder: FolderEntity): ImageVector = when (folder.roleEnum) {
    FolderRole.INBOX -> Icons.Filled.Email
    FolderRole.SENT -> Icons.Filled.Send
    FolderRole.DRAFTS -> Icons.Filled.Edit
    FolderRole.TRASH -> Icons.Filled.Delete
    FolderRole.SPAM -> Icons.Filled.Warning
    else -> Icons.Filled.List
}
