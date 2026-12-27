package ru.mailmind.app.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

data class CategoryCount(val category: String, val count: Int)

data class MessageUidRow(val id: Long, val uid: Long)

@Dao
interface AccountDao {
    @Query("SELECT * FROM accounts ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts ORDER BY createdAt ASC")
    suspend fun getAll(): List<AccountEntity>

    @Query("SELECT * FROM accounts WHERE id = :id")
    suspend fun getById(id: Long): AccountEntity?

    @Query("SELECT * FROM accounts WHERE id = :id")
    fun observeById(id: Long): Flow<AccountEntity?>

    @Query("SELECT * FROM accounts WHERE email = :email LIMIT 1")
    suspend fun getByEmail(email: String): AccountEntity?

    @Query("SELECT COUNT(*) FROM accounts")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(account: AccountEntity): Long

    @Update
    suspend fun update(account: AccountEntity)

    @Query("UPDATE accounts SET lastSyncAt = :time, lastSyncError = :error WHERE id = :id")
    suspend fun updateSyncState(id: Long, time: Long, error: String?)

    @Delete
    suspend fun delete(account: AccountEntity)

    @Query("DELETE FROM accounts WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface FolderDao {
    @Query(
        "SELECT * FROM folders WHERE accountId = :accountId ORDER BY " +
            "CASE role WHEN 'INBOX' THEN 0 WHEN 'SENT' THEN 1 WHEN 'DRAFTS' THEN 2 " +
            "WHEN 'ARCHIVE' THEN 3 WHEN 'SPAM' THEN 4 WHEN 'TRASH' THEN 5 ELSE 6 END, " +
            "name COLLATE NOCASE",
    )
    fun observeFolders(accountId: Long): Flow<List<FolderEntity>>

    @Query("SELECT * FROM folders WHERE accountId = :accountId")
    suspend fun getFolders(accountId: Long): List<FolderEntity>

    @Query("SELECT * FROM folders WHERE accountId = :accountId AND name = :name")
    suspend fun getFolder(accountId: Long, name: String): FolderEntity?

    @Query("SELECT * FROM folders WHERE accountId = :accountId AND role = :role LIMIT 1")
    suspend fun getByRole(accountId: Long, role: String): FolderEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(folder: FolderEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(folders: List<FolderEntity>)

    @Query("DELETE FROM folders WHERE accountId = :accountId AND name NOT IN (:names)")
    suspend fun deleteMissing(accountId: Long, names: List<String>)

    @Query(
        "UPDATE folders SET lastSeenUid = :uid, lastUidValidity = :validity, " +
            "unreadCount = :unread, updatedAt = :now " +
            "WHERE accountId = :accountId AND name = :name",
    )
    suspend fun updateCursor(
        accountId: Long,
        name: String,
        uid: Long,
        validity: Long?,
        unread: Int,
        now: Long,
    )

    @Query(
        "UPDATE folders SET unreadCount = CASE WHEN unreadCount > 0 THEN unreadCount - 1 ELSE 0 END " +
            "WHERE accountId = :accountId AND name = :folder",
    )
    suspend fun decrementUnread(accountId: Long, folder: String)

    @Query(
        "UPDATE folders SET unreadCount = MAX(0, unreadCount + :delta) " +
            "WHERE accountId = :accountId AND name = :folder",
    )
    suspend fun adjustUnread(accountId: Long, folder: String, delta: Int)

    @Query("DELETE FROM folders WHERE accountId = :accountId")
    suspend fun deleteForAccount(accountId: Long)
}

@Dao
interface MessageDao {
    @Query(
        "SELECT * FROM messages WHERE accountId = :accountId AND folder = :folder " +
            "AND (:category IS NULL OR category = :category) " +
            "AND (:query = '' OR searchText LIKE '%' || :query || '%') " +
            "ORDER BY receivedAt DESC LIMIT :limit",
    )
    fun observeMessages(
        accountId: Long,
        folder: String,
        category: String?,
        query: String,
        limit: Int,
    ): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE id = :id")
    fun observeById(id: Long): Flow<MessageEntity?>

    @Query("SELECT * FROM messages WHERE id = :id")
    suspend fun getById(id: Long): MessageEntity?

    @Query("SELECT * FROM messages WHERE id IN (:ids)")
    suspend fun getByIds(ids: List<Long>): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE accountId = :accountId AND folder = :folder AND uid = :uid")
    suspend fun getByKey(accountId: Long, folder: String, uid: Long): MessageEntity?

    @Query("SELECT id, uid FROM messages WHERE accountId = :accountId AND folder = :folder")
    suspend fun getUidRows(accountId: Long, folder: String): List<MessageUidRow>

    @Query("SELECT MIN(uid) FROM messages WHERE accountId = :accountId AND folder = :folder")
    suspend fun getMinUid(accountId: Long, folder: String): Long?

    @Query("SELECT * FROM messages WHERE accountId = :accountId AND messageId = :messageId LIMIT 1")
    suspend fun getByMessageId(accountId: Long, messageId: String): MessageEntity?

    @Query(
        "SELECT * FROM messages WHERE accountId = :accountId AND messageId = :messageId " +
            "AND category IS NOT NULL AND classificationSource IS NOT NULL " +
            "ORDER BY CASE classificationSource WHEN 'AI' THEN 0 ELSE 1 END, " +
            "COALESCE(classifiedAt, 0) DESC LIMIT 1",
    )
    suspend fun getClassifiedByMessageId(accountId: Long, messageId: String): MessageEntity?

    @Query(
        "SELECT * FROM messages WHERE accountId = :accountId AND folder = :folder " +
            "AND category IS NULL ORDER BY receivedAt DESC LIMIT :limit",
    )
    suspend fun getUnclassified(accountId: Long, folder: String, limit: Int): List<MessageEntity>

    @Query(
        "SELECT * FROM messages WHERE accountId = :accountId AND folder = :folder " +
            "AND classificationSource = 'LOCAL' ORDER BY receivedAt DESC LIMIT :limit",
    )
    suspend fun getLocalClassified(accountId: Long, folder: String, limit: Int): List<MessageEntity>

    @Query(
        "SELECT * FROM messages WHERE accountId = :accountId AND folder = :folder " +
            "AND category IS NOT NULL AND classificationSource = 'AI' " +
            "ORDER BY receivedAt DESC LIMIT :limit",
    )
    suspend fun getAiClassifiedForSort(
        accountId: Long,
        folder: String,
        limit: Int,
    ): List<MessageEntity>

    @Query(
        "SELECT COUNT(*) FROM messages WHERE accountId = :accountId AND folder = :folder " +
            "AND category IS NULL",
    )
    fun observeUnclassifiedCount(accountId: Long, folder: String): Flow<Int>

    @Query(
        "SELECT COUNT(*) FROM messages WHERE accountId = :accountId AND folder = :folder " +
            "AND classificationSource = 'LOCAL'",
    )
    fun observeLocalClassifiedCount(accountId: Long, folder: String): Flow<Int>

    @Query(
        "SELECT category AS category, COUNT(*) AS count FROM messages " +
            "WHERE accountId = :accountId AND folder = :folder AND category IS NOT NULL " +
            "GROUP BY category",
    )
    fun observeCategoryCounts(accountId: Long, folder: String): Flow<List<CategoryCount>>

    @Query(
        "SELECT COUNT(*) FROM messages WHERE accountId = :accountId AND folder = :folder",
    )
    suspend fun countInFolder(accountId: Long, folder: String): Int

    @Query("SELECT COUNT(*) FROM messages WHERE accountId = :accountId")
    suspend fun countForAccount(accountId: Long): Int

    @Query("SELECT COUNT(*) FROM messages WHERE accountId = :accountId AND isSeen = 0")
    suspend fun countUnreadForAccount(accountId: Long): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(message: MessageEntity): Long

    @Update
    suspend fun update(message: MessageEntity)

    @Query("UPDATE messages SET isSeen = :seen, isFlagged = :flagged WHERE id = :id")
    suspend fun updateFlags(id: Long, seen: Boolean, flagged: Boolean)

    @Query("UPDATE messages SET isSeen = :seen WHERE id IN (:ids)")
    suspend fun updateSeen(ids: List<Long>, seen: Boolean)

    @Query("UPDATE messages SET folder = :folder, uid = :uid WHERE id = :id")
    suspend fun updateFolderAndUid(id: Long, folder: String, uid: Long)

    @Query(
        "UPDATE messages SET category = :category, importance = :importance, " +
            "needsReply = :needsReply, summary = :summary, reason = :reason, " +
            "confidence = :confidence, classifiedAt = :classifiedAt, " +
            "classificationSource = :source WHERE id = :id",
    )
    suspend fun updateClassification(
        id: Long,
        category: String,
        importance: Int,
        needsReply: Boolean,
        summary: String,
        reason: String,
        confidence: Double,
        classifiedAt: Long,
        source: String,
    )

    @Query("DELETE FROM messages WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM messages WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    /** Удаляет только устаревшую запись, не задевая письмо, которое уже перенесли в другую папку. */
    @Query("DELETE FROM messages WHERE id = :id AND accountId = :accountId AND folder = :folder")
    suspend fun deleteStale(id: Long, accountId: Long, folder: String)

    @Query("DELETE FROM messages WHERE accountId = :accountId AND folder = :folder")
    suspend fun deleteForFolder(accountId: Long, folder: String)
}

@Dao
interface ClassificationCacheDao {
    @Query(
        "SELECT * FROM classification_cache WHERE accountId = :accountId " +
            "AND messageId = :messageId LIMIT 1",
    )
    suspend fun get(accountId: Long, messageId: String): ClassificationCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: ClassificationCacheEntity)
}
