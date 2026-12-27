@file:OptIn(ExperimentalMaterial3Api::class)

package ru.mailmind.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ru.mailmind.app.data.AccountEntity
import ru.mailmind.app.data.FolderEntity
import ru.mailmind.app.model.FolderRole
import ru.mailmind.app.model.FolderSortTargets
import ru.mailmind.app.model.MailCategory
import ru.mailmind.app.model.MailProvider
import ru.mailmind.app.model.mailMindChildNameFor
import ru.mailmind.app.ui.SectionHeader
import ru.mailmind.app.ui.buildFolderTreeRows

private val SORTABLE_CATEGORIES = MailCategory.entries.filter { it != MailCategory.SPAM }

@Composable
fun FolderMappingSection(
    account: AccountEntity?,
    ui: SettingsUiState,
    onSelect: (MailCategory, String) -> Unit,
    onUseMailMindForAll: () -> Unit,
) {
    SectionHeader(text = "Сортировка по папкам")
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (account == null) {
                Text(
                    text = "Добавьте почтовый ящик, чтобы настроить папки для сортировки.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                return@Column
            }
            if (ui.mappingAccountId != account.id) {
                Text(
                    text = "Загружаем папки ящика…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                return@Column
            }

            val separatorChar = ui.folderSeparator?.firstOrNull() ?: '/'
            val folderRows = remember(ui.mappingFolders, ui.folderSeparator) {
                buildFolderTreeRows(ui.mappingFolders, ui.folderSeparator?.firstOrNull())
            }
            val customFolderRows = folderRows.filter { it.folder.roleEnum == FolderRole.CUSTOM }
            var expandedCategory by remember { mutableStateOf<MailCategory?>(null) }

            Text(
                text = "Ящик: ${account.email}",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = "Письма, которые ИИ разрешил сортировать, переносятся в выбранные папки. " +
                    "По умолчанию это группа MailMind под «Входящими»: INBOX/MailMind/… . " +
                    "Изменения сохраняются сразу.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            for (category in SORTABLE_CATEGORIES) {
                val target = ui.folderMappings[category.key] ?: FolderSortTargets.MAILMIND
                val label = mappingTargetLabel(
                    category = category,
                    target = target,
                    provider = account.providerEnum,
                    folders = ui.mappingFolders,
                    separator = separatorChar,
                )
                Box(modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { expandedCategory = category },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = category.title,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = label,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        Icon(Icons.Filled.ArrowDropDown, contentDescription = "Выбрать папку")
                    }
                    DropdownMenu(
                        expanded = expandedCategory == category,
                        onDismissRequest = { expandedCategory = null },
                    ) {
                        DropdownMenuItem(
                            text = { Text("MailMind под «Входящими» — создать/использовать группу") },
                            onClick = {
                                onSelect(category, FolderSortTargets.MAILMIND)
                                expandedCategory = null
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Не сортировать — оставлять во «Входящих»") },
                            onClick = {
                                onSelect(category, FolderSortTargets.NONE)
                                expandedCategory = null
                            },
                        )
                        if (customFolderRows.isNotEmpty()) {
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        "Существующие папки",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                },
                                onClick = {},
                                enabled = false,
                            )
                            for (row in customFolderRows) {
                                DropdownMenuItem(
                                    text = {
                                        Text(formatFolderPath(row.folder, separatorChar))
                                    },
                                    onClick = {
                                        onSelect(category, row.folder.name)
                                        expandedCategory = null
                                    },
                                )
                            }
                        }
                    }
                }
            }

            OutlinedButton(
                onClick = onUseMailMindForAll,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
            ) {
                Text("Все категории — в MailMind под «Входящими»")
            }
            Text(
                text = "Существующие папки можно выбрать в списке каждой категории. " +
                    "Старые папки MailMind — … в корне остаются как есть: приложение не " +
                    "переносит их и не удаляет автоматически.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun mappingTargetLabel(
    category: MailCategory,
    target: String,
    provider: MailProvider,
    folders: List<FolderEntity>,
    separator: Char,
): String = when (target) {
    FolderSortTargets.NONE -> "Не сортировать — оставлять во «Входящих»"
    FolderSortTargets.MAILMIND -> {
        val child = category.mailMindChildNameFor(provider)
        "INBOX › MailMind › $child"
    }
    else -> folders.firstOrNull { it.name == target }
        ?.let { formatFolderPath(it, separator) }
        ?: "$target (папка не найдена)"
}

private fun formatFolderPath(folder: FolderEntity, separator: Char): String =
    folder.name.split(separator).joinToString(" › ")
