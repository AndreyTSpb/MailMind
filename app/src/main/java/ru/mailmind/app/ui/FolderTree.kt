package ru.mailmind.app.ui

import ru.mailmind.app.data.FolderEntity
import ru.mailmind.app.model.FolderRole

data class FolderTreeRow(
    val folder: FolderEntity,
    val depth: Int,
    val label: String,
    val pathLabel: String,
    val hasChildren: Boolean,
    val unreadTotal: Int,
)

/**
 * Разворачивает плоский список IMAP-папок в дерево для меню и настроек.
 * Разделитель иерархии берётся из настройки (её сохраняет синхронизация),
 * а если её ещё нет — выводится из имён вложенных папок.
 */
fun buildFolderTreeRows(
    folders: List<FolderEntity>,
    separatorHint: Char? = null,
): List<FolderTreeRow> {
    if (folders.isEmpty()) return emptyList()
    val separator = resolveFolderSeparator(folders, separatorHint)
    val names = folders.map { it.name }
    val parentOf = folders.associate { folder ->
        val parent = names
            .asSequence()
            .filter { candidate ->
                candidate.length < folder.name.length &&
                    folder.name.startsWith(candidate) &&
                    folder.name[candidate.length] == separator
            }
            .maxByOrNull { it.length }
        folder.name to parent
    }
    val children = folders.groupBy { parentOf[it.name] }
    val rows = mutableListOf<FolderTreeRow>()
    val visited = mutableSetOf<String>()
    val unreadTotals = mutableMapOf<String, Int>()
    val calculatingUnread = mutableSetOf<String>()

    fun totalUnread(folder: FolderEntity): Int {
        unreadTotals[folder.name]?.let { return it }
        if (!calculatingUnread.add(folder.name)) return folder.unreadCount
        val total = folder.unreadCount + children[folder.name].orEmpty()
            .filter { it.name != folder.name }
            .sumOf { totalUnread(it) }
        calculatingUnread.remove(folder.name)
        unreadTotals[folder.name] = total
        return total
    }
    folders.forEach { totalUnread(it) }

    fun visit(folder: FolderEntity, depth: Int, parentPath: String?) {
        if (!visited.add(folder.name)) return
        val childFolders = children[folder.name].orEmpty()
            .sortedWith(compareBy<FolderEntity> { roleOrder(it.roleEnum) }.thenBy { it.name.lowercase() })
        val label = if (depth == 0) {
            folderDisplayName(folder)
        } else if (folder.roleEnum == FolderRole.CUSTOM) {
            folder.name.substringAfterLast(separator)
        } else {
            folder.roleEnum.title
        }
        val pathLabel = if (parentPath == null) label else "$parentPath › $label"
        rows += FolderTreeRow(
            folder = folder,
            depth = depth,
            label = label,
            pathLabel = pathLabel,
            hasChildren = childFolders.isNotEmpty(),
            unreadTotal = unreadTotals[folder.name] ?: folder.unreadCount,
        )
        childFolders.forEach { visit(it, depth + 1, pathLabel) }
    }

    children[null].orEmpty()
        .sortedWith(compareBy<FolderEntity> { roleOrder(it.roleEnum) }.thenBy { it.name.lowercase() })
        .forEach { visit(it, 0, null) }
    // На случай циклических или сиротских данных: показываем всё, что не посетили.
    folders.forEach { if (it.name !in visited) visit(it, 0, null) }
    return rows
}

/** Оставляет строки, не скрытые под свёрнутыми родителями. */
fun visibleFolderRows(
    rows: List<FolderTreeRow>,
    collapsedFolders: Set<String>,
): List<FolderTreeRow> {
    val result = mutableListOf<FolderTreeRow>()
    val hiddenDepth = ArrayDeque<Int>()
    for (row in rows) {
        while (hiddenDepth.isNotEmpty() && row.depth <= hiddenDepth.last()) {
            hiddenDepth.removeLast()
        }
        if (hiddenDepth.isNotEmpty()) continue
        result += row
        if (row.hasChildren && row.folder.name in collapsedFolders) {
            hiddenDepth.addLast(row.depth)
        }
    }
    return result
}

private fun roleOrder(role: FolderRole): Int = when (role) {
    FolderRole.INBOX -> 0
    FolderRole.SENT -> 1
    FolderRole.DRAFTS -> 2
    FolderRole.ARCHIVE -> 3
    FolderRole.SPAM -> 4
    FolderRole.TRASH -> 5
    FolderRole.CUSTOM -> 6
}

private fun resolveFolderSeparator(folders: List<FolderEntity>, hint: Char?): Char {
    if (hint != null && hint != '\u0000') return hint
    val names = folders.map { it.name }
    val preferred = listOf('/', '|', '.', '\\')
    var best: Char? = null
    var bestCount = 0
    for (candidate in preferred) {
        var count = 0
        for (name in names) {
            for (possibleParent in names) {
                if (possibleParent.length < name.length &&
                    name.startsWith(possibleParent) &&
                    name[possibleParent.length] == candidate
                ) {
                    count += 1
                }
            }
        }
        if (count > bestCount) {
            best = candidate
            bestCount = count
        }
    }
    return best ?: '/'
}
