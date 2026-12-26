package ru.mailmind.app.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import ru.mailmind.app.model.AccountConnection
import ru.mailmind.app.model.ConnectionSecurity
import ru.mailmind.app.model.FolderRole
import ru.mailmind.app.model.MailCategory
import ru.mailmind.app.model.MailProvider

@Entity(
    tableName = "accounts",
    indices = [Index(value = ["email"], unique = true)],
)
data class AccountEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val email: String,
    val displayName: String,
    val provider: String,
    val imapHost: String,
    val imapPort: Int,
    val imapSecurity: String,
    val smtpHost: String,
    val smtpPort: Int,
    val smtpSecurity: String,
    val createdAt: Long,
    val lastSyncAt: Long? = null,
    val lastSyncError: String? = null,
) {
    val providerEnum: MailProvider
        get() = MailProvider.entries.firstOrNull { it.name == provider } ?: MailProvider.OTHER

    val imapSecurityEnum: ConnectionSecurity
        get() = ConnectionSecurity.entries.firstOrNull { it.name == imapSecurity } ?: ConnectionSecurity.SSL_TLS

    val smtpSecurityEnum: ConnectionSecurity
        get() = ConnectionSecurity.entries.firstOrNull { it.name == smtpSecurity } ?: ConnectionSecurity.SSL_TLS

    fun toConnection(): AccountConnection = AccountConnection(
        email = email,
        displayName = displayName,
        provider = providerEnum,
        imapHost = imapHost,
        imapPort = imapPort,
        imapSecurity = imapSecurityEnum,
        smtpHost = smtpHost,
        smtpPort = smtpPort,
        smtpSecurity = smtpSecurityEnum,
    )
}

@Entity(
    tableName = "folders",
    primaryKeys = ["accountId", "name"],
    foreignKeys = [
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["accountId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["accountId"])],
)
data class FolderEntity(
    val accountId: Long,
    val name: String,
    val role: String = FolderRole.CUSTOM.key,
    val unreadCount: Int = 0,
    val lastSeenUid: Long = 0,
    val lastUidValidity: Long? = null,
    val updatedAt: Long = 0,
) {
    val roleEnum: FolderRole
        get() = FolderRole.fromKey(role)
}

@Entity(
    tableName = "messages",
    foreignKeys = [
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["accountId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["accountId", "folder", "uid"], unique = true),
        Index(value = ["accountId", "folder", "receivedAt"]),
        Index(value = ["accountId", "category"]),
        Index(value = ["accountId", "messageId"]),
    ],
)
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val accountId: Long,
    val folder: String,
    val uid: Long,
    val messageId: String,
    val threadKey: String = "",
    val fromName: String = "",
    val fromAddress: String = "",
    val to: String = "",
    val cc: String = "",
    val subject: String = "",
    val snippet: String = "",
    val bodyText: String = "",
    val searchText: String = "",
    val receivedAt: Long = 0,
    val size: Long = 0,
    val isSeen: Boolean = false,
    val isFlagged: Boolean = false,
    val hasAttachments: Boolean = false,
    val attachments: String = "",
    val category: String? = null,
    val importance: Int = 0,
    val needsReply: Boolean = false,
    val summary: String? = null,
    val reason: String? = null,
    val confidence: Double? = null,
    val classifiedAt: Long? = null,
    val classificationSource: String? = null,
) {
    val categoryEnum: MailCategory?
        get() = MailCategory.fromKey(category)

    val attachmentNames: List<String>
        get() = attachments.lines().map { it.trim() }.filter { it.isNotEmpty() }

    val isClassified: Boolean
        get() = category != null
}

/**
 * Разметка письма, привязанная к стабильному RFC Message-ID, а не к папке и UID.
 * Нужна, чтобы при переносе письма в другой папке (новый UID) не отправлять его
 * в ИИ заново.
 */
@Entity(
    tableName = "classification_cache",
    primaryKeys = ["accountId", "messageId"],
)
data class ClassificationCacheEntity(
    val accountId: Long,
    val messageId: String,
    val category: String,
    val importance: Int,
    val needsReply: Boolean,
    val summary: String,
    val reason: String,
    val confidence: Double,
    val classifiedAt: Long,
    val classificationSource: String,
)
