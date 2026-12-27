package ru.mailmind.app.mail

import ru.mailmind.app.model.FolderRole

data class FolderRoleCandidate(
    val name: String,
    val attributes: List<String> = emptyList(),
)

/**
 * Назначает системные роли папкам так, чтобы на ящик была ровно одна «Корзина»,
 * один «Спам» и т. д. Главный источник — IMAP-атрибуты special-use; имена
 * используются только как запасной вариант и не для произвольных вложенных папок.
 */
object FolderRoleDetector {
    private val ROLE_ORDER = listOf(
        FolderRole.INBOX,
        FolderRole.SENT,
        FolderRole.DRAFTS,
        FolderRole.TRASH,
        FolderRole.SPAM,
        FolderRole.ARCHIVE,
    )

    private val ATTRIBUTE_BY_ROLE = mapOf(
        FolderRole.INBOX to "\\inbox",
        FolderRole.SENT to "\\sent",
        FolderRole.DRAFTS to "\\drafts",
        FolderRole.TRASH to "\\trash",
        FolderRole.SPAM to "\\junk",
        FolderRole.ARCHIVE to "\\archive",
    )

    private val NAME_ALIASES = mapOf(
        FolderRole.INBOX to setOf("inbox"),
        FolderRole.SENT to setOf(
            "sent", "sentmail", "sentitems", "sentmessages",
            "отправленные", "отправленныеписьма", "отправлено",
        ),
        FolderRole.DRAFTS to setOf("draft", "drafts", "черновик", "черновики"),
        FolderRole.TRASH to setOf(
            "trash", "bin", "deleteditems", "deletedmessages",
            "корзина", "удаленные", "удаленныеписьма",
        ),
        FolderRole.SPAM to setOf(
            "spam", "junk", "junkmail", "junkemail", "bulk", "bulkmail",
            "спам", "нежелательнаяпочта", "нежелательные",
        ),
        FolderRole.ARCHIVE to setOf("archive", "archives", "архив", "архивы"),
    )

    private val GMAIL_PARENTS = setOf("[gmail]", "gmail")

    private data class Entry(
        val index: Int,
        val name: String,
        val attributes: Set<String>,
        val depth: Int,
        val parent: String?,
        val normalizedLeaf: String,
    )

    fun assign(
        folders: List<FolderRoleCandidate>,
        separator: Char?,
    ): Map<String, FolderRole> {
        val sep = separator?.takeUnless { it == '\u0000' } ?: '/'
        val entries = folders.mapIndexed { index, folder ->
            val name = folder.name
            val lower = name.lowercase().replace('ё', 'е')
            val leaf = lower.substringAfterLast(sep)
            val parent = if (lower.contains(sep)) {
                lower.substringBeforeLast(sep).takeIf { it.isNotEmpty() }
            } else {
                null
            }
            Entry(
                index = index,
                name = name,
                attributes = folder.attributes.map { it.trim().lowercase() }.toSet(),
                depth = name.count { it == sep },
                parent = parent,
                normalizedLeaf = normalize(leaf),
            )
        }

        val roles = LinkedHashMap<String, FolderRole>()
        val selected = mutableSetOf<String>()

        // 1. IMAP special-use атрибуты — самый надёжный источник.
        for (role in ROLE_ORDER) {
            val marker = ATTRIBUTE_BY_ROLE[role] ?: continue
            val chosen = entries
                .filter { it.name !in selected && marker in it.attributes }
                .sortedWith(
                    compareBy<Entry> { it.depth }
                        .thenBy { if (it.normalizedLeaf == normalize(role.title)) 0 else 1 }
                        .thenBy { it.name.length }
                        .thenBy { it.index },
                )
                .firstOrNull()
                ?: continue
            roles[chosen.name] = role
            selected += chosen.name
        }

        // 2. Запасной вариант по имени: только корневые папки или стандартные
        //    системные контейнеры вроде [Gmail]. Вложенный INBOX/Спам сюда не попадёт.
        for (role in ROLE_ORDER) {
            if (role in roles.values) continue
            val aliases = NAME_ALIASES[role].orEmpty()
            val chosen = entries
                .filter { it.name !in selected }
                .filter { entry ->
                    val allowedPosition = entry.depth == 0 || entry.parent in GMAIL_PARENTS
                    allowedPosition && entry.normalizedLeaf in aliases
                }
                .sortedWith(
                    compareBy<Entry> { if (it.depth == 0) 0 else 1 }
                        .thenBy { it.name.length }
                        .thenBy { it.index },
                )
                .firstOrNull()
                ?: continue
            roles[chosen.name] = role
            selected += chosen.name
        }

        return folders.associate { folder ->
            folder.name to (roles[folder.name] ?: FolderRole.CUSTOM)
        }
    }

    private fun normalize(value: String): String =
        value.lowercase()
            .replace('ё', 'е')
            .filter { it.isLetterOrDigit() }
}
